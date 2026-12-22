package server

import (
	"context"
	"database/sql"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"
)

// 目前的服務條款版本；條款內容有重大修改時加 1，舊版會員下次開 APP 需重新同意
const currentTermsVersion = 1

var errVIPRequired = apiError{http.StatusForbidden, CodeVIPRequired, "此功能僅限 VIP 會員使用", 0}

// isVIP VIP 到期時間在未來才算
func (s *Server) isVIP(ctx context.Context, uid int64) (bool, error) {
	var until sql.NullTime
	if err := s.db.QueryRowContext(ctx, `SELECT vip_until FROM users WHERE id = ?`, uid).Scan(&until); err != nil {
		return false, err
	}
	return until.Valid && until.Time.After(time.Now()), nil
}

// ---------- VIP 申請 ----------

type vipRequestReq struct {
	Note string `json:"note"`
}

// POST /me/vip-request：送出申請，等後台審核（同時只能有一筆待審）
func (s *Server) handleVIPRequest(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	if e := s.rateLimit(ctx, "rl:vipreq:user:"+itoa(ai.UserID), 5, 24*time.Hour); e != nil {
		s.fail(w, *e)
		return
	}
	var req vipRequestReq
	if err := decodeJSON(w, r, &req); err != nil || !textOK(req.Note, 200) {
		s.fail(w, errBadRequest)
		return
	}
	if vip, err := s.isVIP(ctx, ai.UserID); err != nil {
		s.internal(w, err)
		return
	} else if vip {
		s.fail(w, badRequest("你已經是 VIP 會員"))
		return
	}
	var n int
	if err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM vip_requests WHERE user_id = ? AND status = 'pending'`, ai.UserID).Scan(&n); err != nil {
		s.internal(w, err)
		return
	}
	if n > 0 {
		s.fail(w, badRequest("已經送出申請，請等候審核"))
		return
	}
	if _, err := s.db.ExecContext(ctx, `INSERT INTO vip_requests (user_id, note) VALUES (?, ?)`, ai.UserID, strings.TrimSpace(req.Note)); err != nil {
		s.internal(w, err)
		return
	}
	s.ok(w, nil)
}

// ---------- 服務條款 ----------

type termsReq struct {
	Version int `json:"version"`
}

// POST /me/terms：既有會員同意新版服務條款
func (s *Server) handleAcceptTerms(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	var req termsReq
	if err := decodeJSON(w, r, &req); err != nil || req.Version != currentTermsVersion {
		s.fail(w, errBadRequest)
		return
	}
	if _, err := s.db.ExecContext(ctx, `UPDATE users SET terms_version = ?, terms_at = NOW(3) WHERE id = ?`, req.Version, ai.UserID); err != nil {
		s.internal(w, err)
		return
	}
	s.ok(w, nil)
}

// ---------- 檢舉 / 申訴 ----------

type reportReq struct {
	Kind       string `json:"kind"`
	TargetType string `json:"target_type"`
	Target     string `json:"target"`
	Reason     string `json:"reason"`
	Detail     string `json:"detail"`
}

var (
	reportKinds   = map[string]bool{"report": true, "appeal": true}
	reportTargets = map[string]bool{"user": true, "message": true, "share": true, "group": true, "other": true}
	reportReasons = map[string]bool{"copyright": true, "privacy": true, "harass": true, "fraud": true, "other": true}
)

// POST /reports
func (s *Server) handleReport(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	if e := s.rateLimit(ctx, "rl:report:user:"+itoa(ai.UserID), 10, 24*time.Hour); e != nil {
		s.fail(w, *e)
		return
	}
	var req reportReq
	if err := decodeJSON(w, r, &req); err != nil ||
		!reportKinds[req.Kind] || !reportTargets[req.TargetType] || !reportReasons[req.Reason] ||
		!textOK(req.Target, 100) || !textOK(req.Detail, 1000) {
		s.fail(w, errBadRequest)
		return
	}
	detail := strings.TrimSpace(req.Detail)
	if len([]rune(detail)) < 5 {
		s.fail(w, badRequest("請描述發生的情況（至少 5 個字）"))
		return
	}
	target := strings.TrimSpace(req.Target)
	// 對象是使用者時，對應到會員 ID（帳號或 @帳號），方便後台直接處理
	var targetUID any
	if req.TargetType == "user" && target != "" {
		var id int64
		if s.db.QueryRowContext(ctx, `SELECT id FROM users WHERE account = ?`, normalizeAccount(strings.TrimPrefix(target, "@"))).Scan(&id) == nil {
			targetUID = id
		}
	}
	if _, err := s.db.ExecContext(ctx,
		`INSERT INTO reports (reporter_id, kind, target_type, target, target_user_id, reason, detail) VALUES (?, ?, ?, ?, ?, ?, ?)`,
		ai.UserID, req.Kind, req.TargetType, target, targetUID, req.Reason, detail); err != nil {
		s.internal(w, err)
		return
	}
	s.ok(w, nil)
}

type myReport struct {
	ID         int64      `json:"id"`
	Kind       string     `json:"kind"`
	TargetType string     `json:"target_type"`
	Target     string     `json:"target"`
	Reason     string     `json:"reason"`
	Detail     string     `json:"detail"`
	Status     string     `json:"status"`
	Reply      string     `json:"reply"`
	CreatedAt  time.Time  `json:"created_at"`
	HandledAt  *time.Time `json:"handled_at"`
}

// GET /reports/mine：自己提出的檢舉 / 申訴與處理結果（最近 50 筆）
func (s *Server) handleMyReports(w http.ResponseWriter, r *http.Request) {
	rows, err := s.db.QueryContext(r.Context(), `SELECT id, kind, target_type, target, reason, detail, status, admin_reply, created_at, handled_at
		FROM reports WHERE reporter_id = ? ORDER BY id DESC LIMIT 50`, authFrom(r.Context()).UserID)
	if err != nil {
		s.internal(w, err)
		return
	}
	defer rows.Close()
	items := []myReport{}
	for rows.Next() {
		var m myReport
		var ha sql.NullTime
		if err := rows.Scan(&m.ID, &m.Kind, &m.TargetType, &m.Target, &m.Reason, &m.Detail, &m.Status, &m.Reply, &m.CreatedAt, &ha); err != nil {
			s.internal(w, err)
			return
		}
		m.HandledAt = nullTime(ha)
		items = append(items, m)
	}
	s.ok(w, map[string]any{"items": items})
}

type statsReq struct {
	Items int `json:"items"`
}

// POST /me/stats：APP 回報本機物品數（只有數量，供後台統計總物品數）
func (s *Server) handleReportStats(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	if e := s.rateLimit(ctx, "rl:stats:user:"+itoa(ai.UserID), 30, time.Hour); e != nil {
		s.fail(w, *e)
		return
	}
	var req statsReq
	if err := decodeJSON(w, r, &req); err != nil || req.Items < 0 || req.Items > 1_000_000 {
		s.fail(w, errBadRequest)
		return
	}
	if _, err := s.db.ExecContext(ctx, `UPDATE users SET item_count = ?, item_count_at = NOW(3) WHERE id = ?`, req.Items, ai.UserID); err != nil {
		s.internal(w, err)
		return
	}
	s.ok(w, nil)
}

// ---------- 刪除帳號 ----------

type deleteAccountReq struct {
	Password string `json:"password"`
}

// DELETE /me：確認密碼後永久刪除會員與所有伺服器上的資料
func (s *Server) handleDeleteAccount(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	if e := s.rateLimit(ctx, "rl:delacct:user:"+itoa(ai.UserID), 5, 15*time.Minute); e != nil {
		s.fail(w, *e)
		return
	}
	var req deleteAccountReq
	if err := decodeJSON(w, r, &req); err != nil || req.Password == "" || len(req.Password) > 64 {
		s.fail(w, errBadRequest)
		return
	}
	var acct, hash string
	if err := s.db.QueryRowContext(ctx, `SELECT account, password_hash FROM users WHERE id = ?`, ai.UserID).Scan(&acct, &hash); err != nil {
		s.internal(w, err)
		return
	}
	match, err := s.verifyPassword(ctx, req.Password, hash)
	if err != nil {
		s.internal(w, err)
		return
	}
	if !match {
		s.fail(w, apiError{http.StatusBadRequest, CodeOldPasswordWrong, "密碼錯誤", 0})
		return
	}

	// 先記下要刪的檔案與登入 Session（刪除使用者後就查不到了）
	files, sids, err := s.accountLeftovers(ctx, ai.UserID)
	if err != nil {
		s.internal(w, err)
		return
	}
	if err := s.deleteAccountRows(ctx, ai.UserID, acct); err != nil {
		s.internal(w, err)
		return
	}
	for _, sid := range sids {
		s.rdb.Del(context.Background(), s.key("sess", sid))
	}
	for _, f := range files {
		if f != "" {
			_ = os.Remove(s.uploadPath(filepath.Base(f)))
		}
	}
	s.log.Info("account deleted", "user", ai.UserID)
	s.ok(w, nil)
}

func (s *Server) accountLeftovers(ctx context.Context, uid int64) (files, sids []string, err error) {
	collect := func(q string, dst *[]string) error {
		rows, err := s.db.QueryContext(ctx, q, uid)
		if err != nil {
			return err
		}
		defer rows.Close()
		for rows.Next() {
			var v string
			if err := rows.Scan(&v); err != nil {
				return err
			}
			*dst = append(*dst, v)
		}
		return rows.Err()
	}
	if err = collect(`SELECT photo_file FROM shared_items WHERE owner_id = ? AND photo_file <> ''`, &files); err != nil {
		return
	}
	if err = collect(`SELECT avatar_file FROM user_profiles WHERE user_id = ? AND avatar_file <> ''`, &files); err != nil {
		return
	}
	err = collect(`SELECT session_id FROM user_sessions WHERE user_id = ? AND revoked_at IS NULL`, &sids)
	return
}

// deleteAccountRows 一個交易內刪除：私訊（雙方）、自己建立的群組的訊息、登入紀錄、會員本身
// （好友、群組、共享物品、行事曆、個人資料、VIP 申請、檢舉等由外鍵 ON DELETE CASCADE 一併刪除）
func (s *Server) deleteAccountRows(ctx context.Context, uid int64, acct string) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	u := itoa(uid)
	stmts := []struct {
		q    string
		args []any
	}{
		{`DELETE FROM messages WHERE conv LIKE ? OR conv LIKE ?`, []any{"u:" + u + ":%", "u:%:" + u}},
		{`DELETE m FROM messages m JOIN user_groups g ON m.conv = CONCAT('g:', g.id) WHERE g.owner_id = ?`, []any{uid}},
		{`DELETE FROM conversation_reads WHERE conv LIKE ? OR conv LIKE ?`, []any{"u:" + u + ":%", "u:%:" + u}},
		{`DELETE c FROM conversation_reads c JOIN user_groups g ON c.conv = CONCAT('g:', g.id) WHERE g.owner_id = ?`, []any{uid}},
		{`DELETE FROM login_logs WHERE user_id = ? OR account = ?`, []any{uid, acct}},
		{`DELETE FROM users WHERE id = ?`, []any{uid}},
	}
	for _, st := range stmts {
		if _, err := tx.ExecContext(ctx, st.q, st.args...); err != nil {
			return err
		}
	}
	return tx.Commit()
}
