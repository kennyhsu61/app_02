package server

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"strings"
	"time"

	"github.com/redis/go-redis/v9"
)

// AI 模擬穿搭：用使用者的身高、體重、性別、年齡，加上選好的衣服（照片或文字描述），
// 請 Gemini 圖片模型畫出「體型相近的虛構模特兒」穿上這套衣服。不會傳送使用者本人的照片。

const (
	tryOnMaxItems  = 6
	tryOnMaxDesc   = 60
	tryOnMaxItemKB = 400
)

var tryOnSlots = map[string]string{
	"HAT":    "hat",
	"OUTER":  "outerwear / jacket",
	"TOP":    "top",
	"BOTTOM": "pants or skirt",
	"SHOES":  "shoes",
}

type tryOnItem struct {
	Slot  string `json:"slot"`
	Desc  string `json:"desc"`
	Photo string `json:"photo,omitempty"` // Base64 JPEG/PNG，可省略（只用文字描述）
}

type tryOnReq struct {
	Items []tryOnItem `json:"items"`
}

type tryOnQuota struct {
	Enabled   bool `json:"enabled"`
	VIP       bool `json:"vip"`
	Limit     int  `json:"limit"`
	Remaining int  `json:"remaining"`
}

var errTryOnDisabled = apiError{http.StatusServiceUnavailable, CodeServiceUnavailable, "AI 模擬穿搭尚未啟用", 0}

var taipei = time.FixedZone("Asia/Taipei", 8*3600)

// 每天（台灣時間）重新計算
func tryOnDayKey(now time.Time) string { return now.In(taipei).Format("20060102") }

func (s *Server) tryOnUserKey(uid int64, now time.Time) string {
	return "tryon:user:" + itoa(uid) + ":" + tryOnDayKey(now)
}
func (s *Server) tryOnGlobalKey(now time.Time) string { return "tryon:all:" + tryOnDayKey(now) }

func (s *Server) tryOnEnabled() bool { return strings.TrimSpace(s.cfg.AI.GeminiAPIKey) != "" }

func (s *Server) tryOnRemaining(ctx context.Context, uid int64) (int, error) {
	n, err := s.rdb.Get(ctx, s.key(s.tryOnUserKey(uid, time.Now()))).Int()
	if err != nil && !errors.Is(err, redis.Nil) {
		return 0, err
	}
	return max(0, s.cfg.AI.TryOnPerUserDay-n), nil
}

// GET /outfit/tryon/quota
func (s *Server) handleTryOnQuota(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	q := tryOnQuota{Enabled: s.tryOnEnabled(), Limit: s.cfg.AI.TryOnPerUserDay}
	vip, err := s.isVIP(ctx, ai.UserID)
	if err != nil {
		s.internal(w, err)
		return
	}
	q.VIP = vip
	if q.Enabled && vip {
		rem, err := s.tryOnRemaining(ctx, ai.UserID)
		if err != nil {
			s.internal(w, err)
			return
		}
		q.Remaining = rem
	}
	s.ok(w, q)
}

// POST /outfit/tryon
func (s *Server) handleTryOn(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	if !s.tryOnEnabled() {
		s.fail(w, errTryOnDisabled)
		return
	}
	if vip, err := s.isVIP(ctx, ai.UserID); err != nil {
		s.internal(w, err)
		return
	} else if !vip {
		s.fail(w, errVIPRequired)
		return
	}
	var req tryOnReq
	if err := decodeJSONLimit(w, r, &req, int64(tryOnMaxItems*tryOnMaxItemKB*1024*4/3+16<<10)); err != nil {
		var mbe *http.MaxBytesError
		if errors.As(err, &mbe) {
			s.fail(w, badRequest("照片太大"))
			return
		}
		s.fail(w, errBadRequest)
		return
	}
	if len(req.Items) == 0 || len(req.Items) > tryOnMaxItems {
		s.fail(w, badRequest("請選擇 1～6 件衣物"))
		return
	}
	descs := make([]tryOnDesc, 0, len(req.Items))
	imgs := make([][]byte, 0, len(req.Items))
	for _, it := range req.Items {
		if _, ok := tryOnSlots[it.Slot]; !ok || !textOK(it.Desc, tryOnMaxDesc) {
			s.fail(w, errBadRequest)
			return
		}
		d := tryOnDesc{slot: it.Slot, desc: strings.TrimSpace(it.Desc)}
		if it.Photo != "" {
			img, ok := decodeImage(it.Photo, tryOnMaxItemKB)
			if !ok {
				s.fail(w, badRequest("衣物照片格式錯誤或太大"))
				return
			}
			d.hasPhoto = true
			imgs = append(imgs, img)
		}
		if d.desc == "" && !d.hasPhoto {
			s.fail(w, errBadRequest)
			return
		}
		descs = append(descs, d)
	}

	prof, err := s.loadProfile(ctx, ai.UserID)
	if err != nil {
		s.internal(w, err)
		return
	}

	// 先扣次數（每人、全站），失敗時退回
	now := time.Now()
	uk, gk := s.tryOnUserKey(ai.UserID, now), s.tryOnGlobalKey(now)
	un, err := s.incr(ctx, uk, 26*time.Hour)
	if err != nil {
		s.internal(w, err)
		return
	}
	refund := func(keys ...string) {
		for _, k := range keys {
			_ = s.rdb.Decr(context.Background(), s.key(k)).Err()
		}
	}
	if un > int64(s.cfg.AI.TryOnPerUserDay) {
		refund(uk)
		s.fail(w, apiError{http.StatusTooManyRequests, CodeRateLimited, "今天的 AI 模擬穿搭次數已用完，明天再試", 0})
		return
	}
	gn, err := s.incr(ctx, gk, 26*time.Hour)
	if err != nil {
		refund(uk)
		s.internal(w, err)
		return
	}
	if gn > int64(s.cfg.AI.TryOnGlobalDay) {
		refund(uk, gk)
		s.fail(w, apiError{http.StatusTooManyRequests, CodeRateLimited, "今天的 AI 模擬穿搭總量已達上限，明天再試", 0})
		return
	}

	// 生成圖片需要較久，延長這個請求的寫出期限
	_ = http.NewResponseController(w).SetWriteDeadline(time.Now().Add(time.Duration(s.cfg.AI.TryOnTimeoutSec+15) * time.Second))

	prompt := buildTryOnPrompt(prof, now, descs)
	gctx, cancel := context.WithTimeout(ctx, time.Duration(s.cfg.AI.TryOnTimeoutSec)*time.Second)
	defer cancel()
	out, mime, err := s.callGemini(gctx, prompt, imgs)
	if err != nil {
		refund(uk, gk)
		var ue userError
		if errors.As(err, &ue) {
			s.log.Warn("tryon rejected", "user", ai.UserID, "reason", err)
			s.fail(w, apiError{http.StatusBadGateway, CodeServiceUnavailable, string(ue), 0})
			return
		}
		s.log.Error("tryon gemini", "user", ai.UserID, "err", err)
		s.fail(w, apiError{http.StatusBadGateway, CodeServiceUnavailable, "AI 生成失敗，請稍後再試（不會扣次數）", 0})
		return
	}
	s.log.Info("tryon ok", "user", ai.UserID, "items", len(descs), "photos", len(imgs), "bytes", len(out))
	s.ok(w, map[string]any{
		"image":     base64.StdEncoding.EncodeToString(out),
		"mime":      mime,
		"remaining": max(0, s.cfg.AI.TryOnPerUserDay-int(un)),
	})
}

type tryOnDesc struct {
	slot, desc string
	hasPhoto   bool
}

// buildTryOnPrompt 只放身形相關欄位（性別、年齡、身高、體重），不含姓名、帳號等可識別資訊
func buildTryOnPrompt(p *profileDTO, now time.Time, items []tryOnDesc) string {
	var b strings.Builder
	person := "person"
	switch p.Gender {
	case "male":
		person = "man"
	case "female":
		person = "woman"
	}
	b.WriteString("Generate one photorealistic full-body fashion photo of a fictional ")
	if bd, err := time.ParseInLocation("2006-01-02", p.Birthday, taipei); err == nil && p.Birthday != "" {
		age := now.In(taipei).Year() - bd.Year()
		if now.In(taipei).YearDay() < bd.YearDay() {
			age--
		}
		if age >= 3 && age <= 110 {
			fmt.Fprintf(&b, "%d-year-old ", age)
		}
	}
	b.WriteString(person)
	if p.HeightCm != nil {
		fmt.Fprintf(&b, ", about %.0f cm tall", *p.HeightCm)
	}
	if p.WeightKg != nil {
		fmt.Fprintf(&b, ", weighing about %.0f kg", *p.WeightKg)
	}
	b.WriteString(". The body shape must match these measurements realistically. The model is not a real or famous person.\n")
	b.WriteString("The model wears exactly this outfit:\n")
	photoNo := 0
	for _, it := range items {
		fmt.Fprintf(&b, "- %s", tryOnSlots[it.slot])
		if it.desc != "" {
			fmt.Fprintf(&b, ": %q", it.desc)
		}
		if it.hasPhoto {
			photoNo++
			fmt.Fprintf(&b, " (copy the color, pattern and style of the item in reference image %d; ignore that photo's background, hangers or any person)", photoNo)
		}
		b.WriteString("\n")
	}
	b.WriteString("Standing front view, natural relaxed pose, the whole body from head to shoes visible, " +
		"plain light grey studio background, soft even lighting, vertical 3:4 portrait. No text, no logos, no watermark.")
	return b.String()
}

// userError 可以直接顯示給使用者的錯誤訊息
type userError string

func (e userError) Error() string { return string(e) }

type geminiPart struct {
	Text       string        `json:"text,omitempty"`
	InlineData *geminiInline `json:"inline_data,omitempty"`
}
type geminiInline struct {
	MimeType string `json:"mime_type"`
	Data     string `json:"data"`
}

// 回應的欄位為 camelCase
type geminiResp struct {
	Candidates []struct {
		FinishReason string `json:"finishReason"`
		Content      struct {
			Parts []struct {
				Text       string `json:"text"`
				InlineData *struct {
					MimeType string `json:"mimeType"`
					Data     string `json:"data"`
				} `json:"inlineData"`
			} `json:"parts"`
		} `json:"content"`
	} `json:"candidates"`
	PromptFeedback *struct {
		BlockReason string `json:"blockReason"`
	} `json:"promptFeedback"`
}

var geminiHTTP = &http.Client{Timeout: 120 * time.Second}

func (s *Server) callGemini(ctx context.Context, prompt string, imgs [][]byte) ([]byte, string, error) {
	parts := []geminiPart{{Text: prompt}}
	for _, img := range imgs {
		mime := "image/jpeg"
		if len(img) > 4 && img[0] == 0x89 && img[1] == 'P' {
			mime = "image/png"
		}
		parts = append(parts, geminiPart{InlineData: &geminiInline{MimeType: mime, Data: base64.StdEncoding.EncodeToString(img)}})
	}
	body, _ := json.Marshal(map[string]any{
		"contents":         []any{map[string]any{"role": "user", "parts": parts}},
		"generationConfig": map[string]any{"responseModalities": []string{"TEXT", "IMAGE"}},
	})
	url := strings.TrimRight(s.cfg.AI.GeminiEndpoint, "/") + "/models/" + s.cfg.AI.GeminiModel + ":generateContent"
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, url, bytes.NewReader(body))
	if err != nil {
		return nil, "", err
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("x-goog-api-key", s.cfg.AI.GeminiAPIKey) // 金鑰放標頭，不會出現在網址或日誌
	resp, err := geminiHTTP.Do(req)
	if err != nil {
		return nil, "", fmt.Errorf("request: %w", err)
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 32<<20))
	if err != nil {
		return nil, "", err
	}
	if resp.StatusCode != http.StatusOK {
		if resp.StatusCode == http.StatusTooManyRequests {
			return nil, "", userError("AI 服務忙碌中，請稍後再試（不會扣次數）")
		}
		return nil, "", fmt.Errorf("status %d: %s", resp.StatusCode, truncate(string(raw), 500))
	}
	var gr geminiResp
	if err := json.Unmarshal(raw, &gr); err != nil {
		return nil, "", fmt.Errorf("decode: %w", err)
	}
	if gr.PromptFeedback != nil && gr.PromptFeedback.BlockReason != "" {
		return nil, "", userError("AI 無法生成這套穿搭，請換幾件衣物再試（不會扣次數）")
	}
	for _, c := range gr.Candidates {
		for _, p := range c.Content.Parts {
			if p.InlineData != nil && strings.HasPrefix(p.InlineData.MimeType, "image/") {
				img, err := base64.StdEncoding.DecodeString(p.InlineData.Data)
				if err != nil {
					return nil, "", fmt.Errorf("image base64: %w", err)
				}
				return img, p.InlineData.MimeType, nil
			}
		}
	}
	if len(gr.Candidates) > 0 {
		s.log.Warn("tryon no image", "finish", gr.Candidates[0].FinishReason)
	}
	return nil, "", userError("AI 沒有產生圖片，請換幾件衣物再試（不會扣次數）")
}
