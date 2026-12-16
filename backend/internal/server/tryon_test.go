package server

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"lifeadmin/internal/config"
)

func TestBuildTryOnPrompt(t *testing.T) {
	h, w := 172.0, 65.0
	p := &profileDTO{Gender: "male", Birthday: "1990-06-01", HeightCm: &h, WeightKg: &w, Bio: "SECRET-BIO", Occupation: "SECRET-JOB"}
	now := time.Date(2026, 12, 15, 12, 0, 0, 0, taipei)
	got := buildTryOnPrompt(p, now, []tryOnDesc{{"TOP", "白色 T 恤", true}, {"SHOES", "黑色運動鞋", false}})
	for _, want := range []string{"36-year-old man", "172 cm", "65 kg", "reference image 1", "shoes", "黑色運動鞋"} {
		if !strings.Contains(got, want) {
			t.Errorf("prompt missing %q:\n%s", want, got)
		}
	}
	// 只送身形資料，不送自介、職業等
	for _, no := range []string{"SECRET", "reference image 2"} {
		if strings.Contains(got, no) {
			t.Errorf("prompt must not contain %q", no)
		}
	}
	// 沒填資料也能產生
	if g := buildTryOnPrompt(&profileDTO{}, now, []tryOnDesc{{"TOP", "上衣", false}}); !strings.Contains(g, "fictional person") {
		t.Errorf("empty profile prompt: %s", g)
	}
}

func TestCallGemini(t *testing.T) {
	png := []byte{0x89, 'P', 'N', 'G', 1, 2, 3}
	var gotKey, gotPath string
	var gotBody map[string]any
	fake := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gotKey, gotPath = r.Header.Get("x-goog-api-key"), r.URL.Path
		b, _ := io.ReadAll(r.Body)
		_ = json.Unmarshal(b, &gotBody)
		if strings.Contains(string(b), "BLOCKME") {
			_, _ = w.Write([]byte(`{"promptFeedback":{"blockReason":"SAFETY"}}`))
			return
		}
		if strings.Contains(string(b), "NOIMG") {
			_, _ = w.Write([]byte(`{"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"sorry"}]}}]}`))
			return
		}
		_, _ = w.Write([]byte(`{"candidates":[{"content":{"parts":[{"text":"here"},{"inlineData":{"mimeType":"image/png","data":"` +
			base64.StdEncoding.EncodeToString(png) + `"}}]}}]}`))
	}))
	defer fake.Close()
	s := &Server{cfg: &config.Config{AI: config.AIConfig{GeminiAPIKey: "k123", GeminiModel: "m1", GeminiEndpoint: fake.URL + "/v1beta/"}}, log: slog.Default()}

	img, mime, err := s.callGemini(context.Background(), "hello", [][]byte{{0xFF, 0xD8, 0xFF, 0}})
	if err != nil || mime != "image/png" || string(img) != string(png) {
		t.Fatalf("got %v %q %v", img, mime, err)
	}
	if gotKey != "k123" || gotPath != "/v1beta/models/m1:generateContent" {
		t.Errorf("key=%q path=%q", gotKey, gotPath)
	}
	parts := gotBody["contents"].([]any)[0].(map[string]any)["parts"].([]any)
	if len(parts) != 2 || parts[1].(map[string]any)["inline_data"].(map[string]any)["mime_type"] != "image/jpeg" {
		t.Errorf("parts = %v", parts)
	}
	var ue userError
	if _, _, err := s.callGemini(context.Background(), "BLOCKME", nil); err == nil || !asUserErr(err, &ue) {
		t.Errorf("blocked: %v", err)
	}
	if _, _, err := s.callGemini(context.Background(), "NOIMG", nil); err == nil || !asUserErr(err, &ue) {
		t.Errorf("no image: %v", err)
	}
}

func asUserErr(err error, ue *userError) bool {
	u, ok := err.(userError)
	*ue = u
	return ok
}

func TestTryOnDayKey(t *testing.T) {
	// UTC 16:30 = 台灣隔天 00:30
	if k := tryOnDayKey(time.Date(2026, 12, 15, 16, 30, 0, 0, time.UTC)); k != "20261216" {
		t.Errorf("day key %s", k)
	}
}
