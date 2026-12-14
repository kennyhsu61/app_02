package server

import (
	"context"
	"database/sql"
	"errors"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

	"lifeadmin/internal/security"
)

// 個人資料：只有本人看得到；頭像：本人、好友、同群組成員看得到

type profileDTO struct {
	Birthday   string   `json:"birthday"` // YYYY-MM-DD 或空白
	Gender     string   `json:"gender"`   // male / female / other / 空白
	HeightCm   *float64 `json:"height_cm"`
	WeightKg   *float64 `json:"weight_kg"`
	Education  string   `json:"education"`
	Occupation string   `json:"occupation"`
	BloodType  string   `json:"blood_type"`
	Bio        string   `json:"bio"`
	AvatarAt   int64    `json:"avatar_at"` // 0 = 沒有頭像
}

const maxAvatarKB = 512

var (
	validGenders    = map[string]bool{"": true, "male": true, "female": true, "other": true}
	validBloodTypes = map[string]bool{"": true, "A": true, "B": true, "O": true, "AB": true}
)

func (s *Server) loadProfile(ctx context.Context, uid int64) (*profileDTO, error) {
	p := &profileDTO{}
	var (
		bd     sql.NullTime
		h, wgt sql.NullFloat64
	)
	err := s.db.QueryRowContext(ctx,
		`SELECT birthday, gender, height_cm, weight_kg, education, occupation, blood_type, bio, avatar_at
		   FROM user_profiles WHERE user_id = ?`, uid).
		Scan(&bd, &p.Gender, &h, &wgt, &p.Education, &p.Occupation, &p.BloodType, &p.Bio, &p.AvatarAt)
	if errors.Is(err, sql.ErrNoRows) {
		return p, nil
	}
	if err != nil {
		return nil, err
	}
	if bd.Valid {
		p.Birthday = bd.Time.Format("2006-01-02")
	}
	if h.Valid {
		p.HeightCm = &h.Float64
	}
	if wgt.Valid {
		p.WeightKg = &wgt.Float64
	}
	return p, nil
}

func textOK(s string, max int) bool { return utf8.RuneCountInString(s) <= max && !strings.ContainsAny(s, "\x00\r") }

// PUT /me/profile：整份覆寫
func (s *Server) handleUpdateProfile(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	var req profileDTO
	if err := decodeJSON(w, r, &req); err != nil {
		s.fail(w, errBadRequest)
		return
	}
	req.Gender = strings.TrimSpace(req.Gender)
	req.BloodType = strings.ToUpper(strings.TrimSpace(req.BloodType))
	req.Education = strings.TrimSpace(req.Education)
	req.Occupation = strings.TrimSpace(req.Occupation)
	req.Bio = strings.TrimSpace(req.Bio)

	var birthday any
	if b := strings.TrimSpace(req.Birthday); b != "" {
		t, err := time.Parse("2006-01-02", b)
		if err != nil || t.Year() < 1900 || t.After(time.Now()) {
			s.fail(w, badRequest("生日格式錯誤"))
			return
		}
		birthday = b
	}
	if !validGenders[req.Gender] || !validBloodTypes[req.BloodType] {
		s.fail(w, errBadRequest)
		return
	}
	if req.HeightCm != nil && (*req.HeightCm < 30 || *req.HeightCm > 260) {
		s.fail(w, badRequest("身高需在 30~260 公分之間"))
		return
	}
	if req.WeightKg != nil && (*req.WeightKg < 2 || *req.WeightKg > 400) {
		s.fail(w, badRequest("體重需在 2~400 公斤之間"))
		return
	}
	if !textOK(req.Education, 32) || !textOK(req.Occupation, 40) || !textOK(req.Bio, 200) {
		s.fail(w, badRequest("個人資料內容太長"))
		return
	}
	_, err := s.db.ExecContext(ctx,
		`INSERT INTO user_profiles (user_id, birthday, gender, height_cm, weight_kg, education, occupation, blood_type, bio)
		 VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
		 ON DUPLICATE KEY UPDATE birthday = VALUES(birthday), gender = VALUES(gender), height_cm = VALUES(height_cm),
		   weight_kg = VALUES(weight_kg), education = VALUES(education), occupation = VALUES(occupation),
		   blood_type = VALUES(blood_type), bio = VALUES(bio)`,
		ai.UserID, birthday, req.Gender, req.HeightCm, req.WeightKg, req.Education, req.Occupation, req.BloodType, req.Bio)
	if err != nil {
		s.internal(w, err)
		return
	}
	p, err := s.loadProfile(ctx, ai.UserID)
	if err != nil {
		s.internal(w, err)
		return
	}
	s.ok(w, p)
}

type avatarReq struct {
	Photo string `json:"photo"` // base64 JPEG / PNG
}

// PUT /me/avatar：上傳頭像
func (s *Server) handleSetAvatar(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	if e := s.rateLimit(ctx, "rl:avatar:user:"+itoa(ai.UserID), 10, time.Hour); e != nil {
		s.fail(w, *e)
		return
	}
	var req avatarReq
	if err := decodeJSONLimit(w, r, &req, int64(maxAvatarKB*1024*4/3+4096)); err != nil {
		var mbe *http.MaxBytesError
		if errors.As(err, &mbe) {
			s.fail(w, badRequest("照片太大，請重新拍攝或選擇較小的照片"))
			return
		}
		s.fail(w, errBadRequest)
		return
	}
	img, ok := decodeImage(req.Photo, maxAvatarKB)
	if !ok {
		s.fail(w, badRequest("照片格式錯誤或太大"))
		return
	}
	if err := os.MkdirAll(s.cfg.Server.UploadDir, 0o750); err != nil {
		s.internal(w, err)
		return
	}
	name := "avatar_" + itoa(ai.UserID) + "_" + security.RandomHex(8) + ".img"
	if err := os.WriteFile(s.uploadPath(name), img, 0o640); err != nil {
		s.internal(w, err)
		return
	}
	old := s.avatarFile(ctx, ai.UserID)
	now := time.Now().UnixMilli()
	if _, err := s.db.ExecContext(ctx,
		`INSERT INTO user_profiles (user_id, avatar_file, avatar_at) VALUES (?, ?, ?)
		 ON DUPLICATE KEY UPDATE avatar_file = VALUES(avatar_file), avatar_at = VALUES(avatar_at)`,
		ai.UserID, name, now); err != nil {
		_ = os.Remove(s.uploadPath(name))
		s.internal(w, err)
		return
	}
	if old != "" {
		_ = os.Remove(s.uploadPath(filepath.Base(old)))
	}
	s.ok(w, map[string]int64{"avatar_at": now})
}

// DELETE /me/avatar
func (s *Server) handleDeleteAvatar(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	old := s.avatarFile(ctx, ai.UserID)
	if _, err := s.db.ExecContext(ctx, `UPDATE user_profiles SET avatar_file = '', avatar_at = 0 WHERE user_id = ?`, ai.UserID); err != nil {
		s.internal(w, err)
		return
	}
	if old != "" {
		_ = os.Remove(s.uploadPath(filepath.Base(old)))
	}
	s.ok(w, nil)
}

func (s *Server) avatarFile(ctx context.Context, uid int64) string {
	var f string
	_ = s.db.QueryRowContext(ctx, `SELECT avatar_file FROM user_profiles WHERE user_id = ?`, uid).Scan(&f)
	return f
}

// 可以看對方頭像：本人、好友、或同一個群組
func (s *Server) canSeeAvatar(ctx context.Context, viewer, target int64) (bool, error) {
	if viewer == target {
		return true, nil
	}
	var n int
	err := s.db.QueryRowContext(ctx,
		`SELECT (SELECT COUNT(*) FROM friendships WHERE user_id = ? AND friend_id = ?) +
		        (SELECT COUNT(*) FROM group_members a JOIN group_members b ON a.group_id = b.group_id
		          WHERE a.user_id = ? AND b.user_id = ?)`, viewer, target, viewer, target).Scan(&n)
	return n > 0, err
}

// GET /users/{id}/avatar
func (s *Server) handleUserAvatar(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	id, ok := parseID(r.PathValue("id"))
	if !ok {
		s.fail(w, errBadRequest)
		return
	}
	allowed, err := s.canSeeAvatar(ctx, ai.UserID, id)
	if err != nil {
		s.internal(w, err)
		return
	}
	file := ""
	if allowed {
		file = s.avatarFile(ctx, id)
	}
	if file == "" {
		s.fail(w, errNotFound) // 沒有頭像或無權限：一律 404，不透露是否存在
		return
	}
	b, err := os.ReadFile(s.uploadPath(filepath.Base(file)))
	if err != nil {
		s.fail(w, errNotFound)
		return
	}
	ct := "image/jpeg"
	if len(b) > 4 && b[0] == 0x89 && b[1] == 'P' {
		ct = "image/png"
	}
	w.Header().Set("Content-Type", ct)
	w.Header().Set("Cache-Control", "private, max-age=600")
	w.Header().Set("Content-Length", strconv.Itoa(len(b)))
	_, _ = w.Write(b)
}
