package server

import (
	"bytes"
	"context"
	"database/sql"
	"encoding/base64"
	"encoding/json"
	"errors"
	"image"
	_ "image/jpeg"
	_ "image/png"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

	"lifeadmin/internal/security"
)

// 共享物品：個人物品存在手機 SQLite，使用者選擇「共享到群組」時，APP 把該物品的快照
// 上傳到 MySQL（shared_items）。物品主控權在擁有者：可隨時更新快照、變更共享群組或停止共享（刪除）。
// 群組成員只能「看」，不能修改。

var (
	uuidRe     = regexp.MustCompile(`^[0-9a-fA-F-]{36}$`)
	categories = map[string]bool{"FOOD": true, "CLOTHES": true, "SHOES": true, "MEDICINE": true, "ELECTRONICS": true, "WEARABLE": true}
)

type upsertShareReq struct {
	Name        string          `json:"name"`
	Category    string          `json:"category"`
	SubCategory string          `json:"sub_category"`
	Payload     json.RawMessage `json:"payload"`
	GroupIDs    []int64         `json:"group_ids"`
	// Photo：Base64 JPEG/PNG；空字串 = 不變更；RemovePhoto = 移除照片
	Photo       string `json:"photo"`
	RemovePhoto bool   `json:"remove_photo"`
}

type sharedItemDTO struct {
	ID          int64           `json:"id"`
	UUID        string          `json:"uuid"`
	Owner       userBrief       `json:"owner"`
	IsMine      bool            `json:"is_mine"`
	Name        string          `json:"name"`
	Category    string          `json:"category"`
	SubCategory string          `json:"sub_category"`
	Payload     json.RawMessage `json:"payload"`
	HasPhoto    bool            `json:"has_photo"`
	GroupIDs    []int64         `json:"group_ids"`
	UpdatedAt   time.Time       `json:"updated_at"`
}

func (s *Server) uploadPath(name string) string {
	return filepath.Join(s.cfg.Server.UploadDir, name)
}

func decodeImage(b64 string, maxKB int) ([]byte, bool) {
	if len(b64) > (maxKB*1024)*4/3+8 {
		return nil, false
	}
	b, err := base64.StdEncoding.DecodeString(b64)
	if err != nil || len(b) > maxKB*1024 {
		return nil, false
	}
	isJPEG := len(b) > 3 && b[0] == 0xFF && b[1] == 0xD8 && b[2] == 0xFF
	isPNG := len(b) > 8 && bytes.Equal(b[:8], []byte{0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'})
	if !isJPEG && !isPNG {
		return nil, false
	}
	// 確認真的是可解析的圖片（不是偽裝成圖片的其他檔案），並限制尺寸避免解壓縮炸彈
	cfg, format, err := image.DecodeConfig(bytes.NewReader(b))
	if err != nil || (format != "jpeg" && format != "png") || cfg.Width <= 0 || cfg.Height <= 0 ||
		cfg.Width > 6000 || cfg.Height > 6000 {
		return nil, false
	}
	return b, true
}

func (s *Server) handleUpsertShare(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	if e := s.rateLimit(ctx, "rl:share:user:"+itoa(ai.UserID), 60, time.Minute); e != nil {
		s.fail(w, *e)
		return
	}
	uuid := strings.ToLower(r.PathValue("uuid"))
	if !uuidRe.MatchString(uuid) {
		s.fail(w, errBadRequest)
		return
	}
	var req upsertShareReq
	limit := int64(s.cfg.Social.MaxPhotoKB*1024*4/3 + 64*1024)
	if err := decodeJSONLimit(w, r, &req, limit); err != nil {
		var mbe *http.MaxBytesError
		if errors.As(err, &mbe) {
			s.fail(w, apiError{http.StatusRequestEntityTooLarge, CodePayloadTooLarge, "照片太大，請重新拍攝或選擇較小的照片", 0})
			return
		}
		s.fail(w, errBadRequest)
		return
	}
	req.Name = strings.TrimSpace(req.Name)
	if n := utf8.RuneCountInString(req.Name); n < 1 || n > 100 || !categories[req.Category] || utf8.RuneCountInString(req.SubCategory) > 32 {
		s.fail(w, errBadRequest)
		return
	}
	if len(req.Payload) == 0 {
		req.Payload = json.RawMessage("{}")
	}
	var obj map[string]any
	if len(req.Payload) > 8*1024 || json.Unmarshal(req.Payload, &obj) != nil {
		s.fail(w, badRequest("物品資料格式錯誤"))
		return
	}
	if len(req.GroupIDs) == 0 {
		s.fail(w, badRequest("請至少選擇一個群組"))
		return
	}
	groups := []int64{}
	seen := map[int64]bool{}
	for _, g := range req.GroupIDs {
		if seen[g] {
			continue
		}
		seen[g] = true
		member, _, err := s.groupRole(ctx, g, ai.UserID)
		if err != nil {
			s.internal(w, err)
			return
		}
		if !member {
			s.fail(w, apiError{http.StatusForbidden, CodeForbidden, "只能共享到你所在的群組", 0})
			return
		}
		groups = append(groups, g)
	}
	var photo []byte
	if req.Photo != "" {
		b, ok := decodeImage(req.Photo, s.cfg.Social.MaxPhotoKB)
		if !ok {
			s.fail(w, apiError{http.StatusRequestEntityTooLarge, CodePayloadTooLarge, "照片格式錯誤或太大", 0})
			return
		}
		photo = b
	}

	// 既有資料
	var (
		id      int64
		oldFile string
	)
	err := s.db.QueryRowContext(ctx, `SELECT id, photo_file FROM shared_items WHERE owner_id = ? AND local_uuid = ?`, ai.UserID, uuid).
		Scan(&id, &oldFile)
	isNew := errors.Is(err, sql.ErrNoRows)
	if err != nil && !isNew {
		s.internal(w, err)
		return
	}
	if isNew {
		var cnt int
		if err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM shared_items WHERE owner_id = ?`, ai.UserID).Scan(&cnt); err != nil {
			s.internal(w, err)
			return
		}
		if cnt >= s.cfg.Social.MaxSharedItems {
			s.fail(w, limitReached("共享物品已達上限 "+strconv.Itoa(s.cfg.Social.MaxSharedItems)+" 件"))
			return
		}
	}

	newFile := oldFile
	if photo != nil {
		newFile = itoa(ai.UserID) + "_" + security.RandomHex(12) + ".img"
		if err := os.MkdirAll(s.cfg.Server.UploadDir, 0o750); err != nil {
			s.internal(w, err)
			return
		}
		if err := os.WriteFile(s.uploadPath(newFile), photo, 0o640); err != nil {
			s.internal(w, err)
			return
		}
	} else if req.RemovePhoto {
		newFile = ""
	}

	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		s.internal(w, err)
		return
	}
	defer tx.Rollback()
	if isNew {
		res, err := tx.ExecContext(ctx,
			`INSERT INTO shared_items (owner_id, local_uuid, name, category, sub_category, payload, photo_file) VALUES (?, ?, ?, ?, ?, ?, ?)`,
			ai.UserID, uuid, req.Name, req.Category, req.SubCategory, string(req.Payload), newFile)
		if err != nil {
			s.internal(w, err)
			return
		}
		id, _ = res.LastInsertId()
	} else {
		// 成員的增減若擁有者手機還沒套用，要疊加在新快照上，避免被覆蓋
		merged, err := s.reapplyPending(ctx, tx, id, req.Payload)
		if err != nil {
			s.internal(w, err)
			return
		}
		req.Payload = merged
		if _, err := tx.ExecContext(ctx,
			`UPDATE shared_items SET name = ?, category = ?, sub_category = ?, payload = ?, photo_file = ?, updated_at = NOW(3) WHERE id = ?`,
			req.Name, req.Category, req.SubCategory, string(req.Payload), newFile, id); err != nil {
			s.internal(w, err)
			return
		}
		if _, err := tx.ExecContext(ctx, `DELETE FROM shared_item_groups WHERE item_id = ?`, id); err != nil {
			s.internal(w, err)
			return
		}
	}
	for _, g := range groups {
		if _, err := tx.ExecContext(ctx, `INSERT INTO shared_item_groups (item_id, group_id) VALUES (?, ?)`, id, g); err != nil {
			s.internal(w, err)
			return
		}
	}
	if err := tx.Commit(); err != nil {
		if photo != nil {
			_ = os.Remove(s.uploadPath(newFile))
		}
		s.internal(w, err)
		return
	}
	if oldFile != "" && oldFile != newFile {
		_ = os.Remove(s.uploadPath(oldFile))
	}
	s.ok(w, map[string]any{"id": id, "uuid": uuid, "group_ids": groups, "has_photo": newFile != ""})
}

// 停止共享：刪除伺服器上的快照與照片（手機上的物品不受影響）
func (s *Server) handleDeleteShare(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	uuid := strings.ToLower(r.PathValue("uuid"))
	if !uuidRe.MatchString(uuid) {
		s.fail(w, errBadRequest)
		return
	}
	var (
		id   int64
		file string
	)
	err := s.db.QueryRowContext(ctx, `SELECT id, photo_file FROM shared_items WHERE owner_id = ? AND local_uuid = ?`, ai.UserID, uuid).
		Scan(&id, &file)
	if errors.Is(err, sql.ErrNoRows) {
		s.ok(w, nil) // 已經不是共享狀態
		return
	}
	if err != nil {
		s.internal(w, err)
		return
	}
	if _, err := s.db.ExecContext(ctx, `DELETE FROM shared_items WHERE id = ?`, id); err != nil {
		s.internal(w, err)
		return
	}
	if file != "" {
		_ = os.Remove(s.uploadPath(file))
	}
	s.ok(w, nil)
}

// 我在群組中看得到的共享物品（含自己的）；可用 group_id 篩選
func (s *Server) handleListShares(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	q := `SELECT DISTINCT si.id, si.local_uuid, si.owner_id, u.account, u.nickname, si.name, si.category, si.sub_category,
	             si.payload, si.photo_file <> '', si.updated_at
	        FROM shared_items si
	        JOIN users u ON u.id = si.owner_id
	        JOIN shared_item_groups sig ON sig.item_id = si.id
	        JOIN group_members gm ON gm.group_id = sig.group_id AND gm.user_id = ?`
	args := []any{ai.UserID}
	if g := r.URL.Query().Get("group_id"); g != "" {
		gid, ok := parseID(g)
		if !ok {
			s.fail(w, errBadRequest)
			return
		}
		q += ` WHERE sig.group_id = ?`
		args = append(args, gid)
	}
	if c := r.URL.Query().Get("category"); c != "" {
		if !categories[c] {
			s.fail(w, errBadRequest)
			return
		}
		if len(args) == 1 {
			q += ` WHERE`
		} else {
			q += ` AND`
		}
		q += ` si.category = ?`
		args = append(args, c)
	}
	q += ` ORDER BY si.updated_at DESC LIMIT 500`
	items, err := s.queryShares(ctx, ai.UserID, q, args...)
	if err != nil {
		s.internal(w, err)
		return
	}
	s.ok(w, map[string]any{"items": items})
}

// 我共享出去的物品（APP 用來同步「共享中」狀態）
func (s *Server) handleMyShares(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	items, err := s.queryShares(ctx, ai.UserID,
		`SELECT si.id, si.local_uuid, si.owner_id, u.account, u.nickname, si.name, si.category, si.sub_category,
		        si.payload, si.photo_file <> '', si.updated_at
		   FROM shared_items si JOIN users u ON u.id = si.owner_id
		  WHERE si.owner_id = ? ORDER BY si.updated_at DESC`, ai.UserID)
	if err != nil {
		s.internal(w, err)
		return
	}
	s.ok(w, map[string]any{"items": items})
}

func (s *Server) queryShares(ctx context.Context, viewer int64, q string, args ...any) ([]sharedItemDTO, error) {
	rows, err := s.db.QueryContext(ctx, q, args...)
	if err != nil {
		return nil, err
	}
	items := []sharedItemDTO{}
	for rows.Next() {
		var d sharedItemDTO
		var payload []byte
		if err := rows.Scan(&d.ID, &d.UUID, &d.Owner.ID, &d.Owner.Account, &d.Owner.Nickname, &d.Name, &d.Category,
			&d.SubCategory, &payload, &d.HasPhoto, &d.UpdatedAt); err != nil {
			rows.Close()
			return nil, err
		}
		d.Payload = json.RawMessage(payload)
		d.IsMine = d.Owner.ID == viewer
		d.GroupIDs = []int64{}
		items = append(items, d)
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return nil, err
	}
	// 共享到哪些群組：擁有者看全部；其他人只看自己也在的群組
	for i := range items {
		gq := `SELECT sig.group_id FROM shared_item_groups sig WHERE sig.item_id = ?`
		gargs := []any{items[i].ID}
		if !items[i].IsMine {
			gq = `SELECT sig.group_id FROM shared_item_groups sig
			        JOIN group_members gm ON gm.group_id = sig.group_id AND gm.user_id = ? WHERE sig.item_id = ?`
			gargs = []any{viewer, items[i].ID}
		}
		gr, err := s.db.QueryContext(ctx, gq, gargs...)
		if err != nil {
			return nil, err
		}
		for gr.Next() {
			var g int64
			if gr.Scan(&g) == nil {
				items[i].GroupIDs = append(items[i].GroupIDs, g)
			}
		}
		gr.Close()
	}
	return items, nil
}

func (s *Server) handleSharePhoto(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	id, ok := parseID(r.PathValue("id"))
	if !ok {
		s.fail(w, errBadRequest)
		return
	}
	var (
		owner int64
		file  string
	)
	err := s.db.QueryRowContext(ctx, `SELECT owner_id, photo_file FROM shared_items WHERE id = ?`, id).Scan(&owner, &file)
	if errors.Is(err, sql.ErrNoRows) || (err == nil && file == "") {
		s.fail(w, errNotFound)
		return
	}
	if err != nil {
		s.internal(w, err)
		return
	}
	if owner != ai.UserID {
		var n int
		if err := s.db.QueryRowContext(ctx,
			`SELECT COUNT(*) FROM shared_item_groups sig JOIN group_members gm ON gm.group_id = sig.group_id
			  WHERE sig.item_id = ? AND gm.user_id = ?`, id, ai.UserID).Scan(&n); err != nil {
			s.internal(w, err)
			return
		}
		if n == 0 {
			s.fail(w, errNotFound)
			return
		}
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
