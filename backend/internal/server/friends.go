package server

import (
	"context"
	"database/sql"
	"errors"
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/redis/go-redis/v9"

	"lifeadmin/internal/security"
)

// 好友 QR Code 內容：lifeadmin://friend?code=<code>
// code 為一次性的隨機 token，存在 Redis（la:inv:<code> = user_id），預設 10 分鐘過期。
// 對方掃描後直接成為雙向好友（出示 QR Code 本身即代表同意）。

type userBrief struct {
	ID       int64  `json:"id"`
	Account  string `json:"account"`
	Nickname string `json:"nickname"`
}

type friendDTO struct {
	userBrief
	Since time.Time `json:"since"`
}

func parseID(s string) (int64, bool) {
	n, err := strconv.ParseInt(s, 10, 64)
	return n, err == nil && n > 0
}

func (s *Server) isFriend(ctx context.Context, a, b int64) (bool, error) {
	var x int
	err := s.db.QueryRowContext(ctx, `SELECT 1 FROM friendships WHERE user_id = ? AND friend_id = ?`, a, b).Scan(&x)
	if errors.Is(err, sql.ErrNoRows) {
		return false, nil
	}
	return err == nil, err
}

func (s *Server) friendCount(ctx context.Context, uid int64) (int, error) {
	var n int
	err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM friendships WHERE user_id = ?`, uid).Scan(&n)
	return n, err
}

// makeFriends 建立雙向好友（已是好友則略過）
func (s *Server) makeFriends(ctx context.Context, a, b int64) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if _, err := tx.ExecContext(ctx, `INSERT IGNORE INTO friendships (user_id, friend_id) VALUES (?, ?), (?, ?)`, a, b, b, a); err != nil {
		return err
	}
	// 雙方之間待回覆的邀請一併完成
	if _, err := tx.ExecContext(ctx,
		`UPDATE friend_requests SET status = 1 WHERE status = 0 AND ((from_user = ? AND to_user = ?) OR (from_user = ? AND to_user = ?))`,
		a, b, b, a); err != nil {
		return err
	}
	return tx.Commit()
}

func (s *Server) checkFriendLimit(ctx context.Context, uids ...int64) *apiError {
	for _, u := range uids {
		n, err := s.friendCount(ctx, u)
		if err != nil {
			e := errInternal
			return &e
		}
		if n >= s.cfg.Social.MaxFriends {
			e := limitReached("好友人數已達上限 " + strconv.Itoa(s.cfg.Social.MaxFriends) + " 人")
			return &e
		}
	}
	return nil
}

func (s *Server) handleListFriends(w http.ResponseWriter, r *http.Request) {
	ai := authFrom(r.Context())
	rows, err := s.db.QueryContext(r.Context(),
		`SELECT u.id, u.account, u.nickname, f.created_at FROM friendships f JOIN users u ON u.id = f.friend_id
		  WHERE f.user_id = ? AND u.status = 1 ORDER BY u.nickname, u.account`, ai.UserID)
	if err != nil {
		s.internal(w, err)
		return
	}
	defer rows.Close()
	items := []friendDTO{}
	for rows.Next() {
		var f friendDTO
		if err := rows.Scan(&f.ID, &f.Account, &f.Nickname, &f.Since); err != nil {
			s.internal(w, err)
			return
		}
		items = append(items, f)
	}
	s.ok(w, map[string]any{"items": items})
}

// 刪除好友：雙向移除（已加入的群組不受影響，群組由建立者管理成員）
func (s *Server) handleDeleteFriend(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	fid, ok := parseID(r.PathValue("id"))
	if !ok {
		s.fail(w, errBadRequest)
		return
	}
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		s.internal(w, err)
		return
	}
	defer tx.Rollback()
	res, err := tx.ExecContext(ctx,
		`DELETE FROM friendships WHERE (user_id = ? AND friend_id = ?) OR (user_id = ? AND friend_id = ?)`, ai.UserID, fid, fid, ai.UserID)
	if err != nil {
		s.internal(w, err)
		return
	}
	if n, _ := res.RowsAffected(); n == 0 {
		s.fail(w, apiError{http.StatusNotFound, CodeNotFriend, "對方不是你的好友", 0})
		return
	}
	if err := tx.Commit(); err != nil {
		s.internal(w, err)
		return
	}
	s.ok(w, nil)
}

// ---------- QR Code 邀請 ----------

func (s *Server) handleCreateInvite(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	if e := s.rateLimit(ctx, "rl:inv:user:"+itoa(ai.UserID), 20, time.Minute); e != nil {
		s.fail(w, *e)
		return
	}
	// 每人同時只保留一組有效邀請碼，產生新的就讓舊的失效
	if old, err := s.rdb.Get(ctx, s.key("invu", itoa(ai.UserID))).Result(); err == nil {
		s.rdb.Del(ctx, s.key("inv", old))
	}
	code := security.RandomB64URL(18)
	ttl := time.Duration(s.cfg.Social.InviteTTLMin) * time.Minute
	pipe := s.rdb.TxPipeline()
	pipe.Set(ctx, s.key("inv", code), ai.UserID, ttl)
	pipe.Set(ctx, s.key("invu", itoa(ai.UserID)), code, ttl)
	if _, err := pipe.Exec(ctx); err != nil {
		s.internal(w, err)
		return
	}
	s.ok(w, map[string]any{
		"code":       code,
		"qr_content": "lifeadmin://friend?code=" + code,
		"expires_in": int(ttl.Seconds()),
	})
}

type acceptInviteReq struct {
	Code string `json:"code"`
}

func (s *Server) handleAcceptInvite(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	if e := s.rateLimit(ctx, "rl:invacc:user:"+itoa(ai.UserID), 20, time.Minute); e != nil {
		s.fail(w, *e)
		return
	}
	var req acceptInviteReq
	if err := decodeJSON(w, r, &req); err != nil {
		s.fail(w, errBadRequest)
		return
	}
	code := strings.TrimSpace(req.Code)
	if i := strings.Index(code, "code="); i >= 0 { // 也接受整串 QR 內容
		code = code[i+5:]
	}
	if code == "" || len(code) > 64 {
		s.fail(w, apiError{http.StatusBadRequest, CodeInviteInvalid, "QR Code 無效或已過期，請對方重新產生", 0})
		return
	}
	v, err := s.rdb.Get(ctx, s.key("inv", code)).Result()
	if errors.Is(err, redis.Nil) {
		s.fail(w, apiError{http.StatusBadRequest, CodeInviteInvalid, "QR Code 無效或已過期，請對方重新產生", 0})
		return
	}
	if err != nil {
		s.internal(w, err)
		return
	}
	inviter, _ := strconv.ParseInt(v, 10, 64)
	if inviter == ai.UserID {
		s.fail(w, badRequest("不能加自己為好友"))
		return
	}
	var u userBrief
	if err := s.db.QueryRowContext(ctx, `SELECT id, account, nickname FROM users WHERE id = ? AND status = 1`, inviter).
		Scan(&u.ID, &u.Account, &u.Nickname); err != nil {
		s.fail(w, apiError{http.StatusBadRequest, CodeInviteInvalid, "QR Code 無效或已過期", 0})
		return
	}
	already, err := s.isFriend(ctx, ai.UserID, inviter)
	if err != nil {
		s.internal(w, err)
		return
	}
	if !already {
		if e := s.checkFriendLimit(ctx, ai.UserID, inviter); e != nil {
			s.fail(w, *e)
			return
		}
		if err := s.makeFriends(ctx, ai.UserID, inviter); err != nil {
			s.internal(w, err)
			return
		}
	}
	s.ok(w, map[string]any{"friend": u, "already": already})
}

// ---------- 以帳號搜尋 + 好友邀請 ----------

func (s *Server) handleSearchUser(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	if e := s.rateLimit(ctx, "rl:search:user:"+itoa(ai.UserID), 30, time.Minute); e != nil {
		s.fail(w, *e)
		return
	}
	acct := normalizeAccount(r.URL.Query().Get("account"))
	if !accountRe.MatchString(acct) {
		s.fail(w, apiError{http.StatusBadRequest, CodeInvalidAccount, "請輸入完整帳號", 0})
		return
	}
	// 只允許完整帳號比對，避免被用來列舉會員
	var u userBrief
	err := s.db.QueryRowContext(ctx, `SELECT id, account, nickname FROM users WHERE account = ? AND status = 1`, acct).
		Scan(&u.ID, &u.Account, &u.Nickname)
	if errors.Is(err, sql.ErrNoRows) {
		s.fail(w, apiError{http.StatusNotFound, CodeNotFound, "找不到此帳號", 0})
		return
	}
	if err != nil {
		s.internal(w, err)
		return
	}
	fr, err := s.isFriend(ctx, ai.UserID, u.ID)
	if err != nil {
		s.internal(w, err)
		return
	}
	s.ok(w, map[string]any{"user": u, "is_friend": fr, "is_self": u.ID == ai.UserID})
}

type friendRequestDTO struct {
	ID        int64     `json:"id"`
	User      userBrief `json:"user"`
	Direction string    `json:"direction"` // in = 別人邀請我, out = 我邀請別人
	CreatedAt time.Time `json:"created_at"`
}

func (s *Server) handleListFriendRequests(w http.ResponseWriter, r *http.Request) {
	ai := authFrom(r.Context())
	rows, err := s.db.QueryContext(r.Context(),
		`SELECT fr.id, fr.from_user, fr.created_at, u.id, u.account, u.nickname
		   FROM friend_requests fr
		   JOIN users u ON u.id = IF(fr.from_user = ?, fr.to_user, fr.from_user)
		  WHERE fr.status = 0 AND (fr.to_user = ? OR fr.from_user = ?)
		  ORDER BY fr.id DESC LIMIT 100`, ai.UserID, ai.UserID, ai.UserID)
	if err != nil {
		s.internal(w, err)
		return
	}
	defer rows.Close()
	items := []friendRequestDTO{}
	for rows.Next() {
		var d friendRequestDTO
		var from int64
		if err := rows.Scan(&d.ID, &from, &d.CreatedAt, &d.User.ID, &d.User.Account, &d.User.Nickname); err != nil {
			s.internal(w, err)
			return
		}
		d.Direction = "in"
		if from == ai.UserID {
			d.Direction = "out"
		}
		items = append(items, d)
	}
	s.ok(w, map[string]any{"items": items})
}

type sendFriendRequestReq struct {
	UserID int64 `json:"user_id"`
}

func (s *Server) handleSendFriendRequest(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	if e := s.rateLimit(ctx, "rl:freq:user:"+itoa(ai.UserID), 20, time.Hour); e != nil {
		s.fail(w, *e)
		return
	}
	var req sendFriendRequestReq
	if err := decodeJSON(w, r, &req); err != nil || req.UserID <= 0 {
		s.fail(w, errBadRequest)
		return
	}
	if req.UserID == ai.UserID {
		s.fail(w, badRequest("不能加自己為好友"))
		return
	}
	var st int
	if err := s.db.QueryRowContext(ctx, `SELECT status FROM users WHERE id = ?`, req.UserID).Scan(&st); err != nil || st != 1 {
		s.fail(w, errNotFound)
		return
	}
	if fr, err := s.isFriend(ctx, ai.UserID, req.UserID); err != nil {
		s.internal(w, err)
		return
	} else if fr {
		s.fail(w, apiError{http.StatusBadRequest, CodeAlreadyFriend, "你們已經是好友了", 0})
		return
	}
	// 對方也已邀請我 → 直接成為好友
	var reverse int64
	err := s.db.QueryRowContext(ctx, `SELECT id FROM friend_requests WHERE from_user = ? AND to_user = ? AND status = 0 LIMIT 1`,
		req.UserID, ai.UserID).Scan(&reverse)
	if err == nil {
		if e := s.checkFriendLimit(ctx, ai.UserID, req.UserID); e != nil {
			s.fail(w, *e)
			return
		}
		if err := s.makeFriends(ctx, ai.UserID, req.UserID); err != nil {
			s.internal(w, err)
			return
		}
		s.ok(w, map[string]any{"status": "friends"})
		return
	}
	if !errors.Is(err, sql.ErrNoRows) {
		s.internal(w, err)
		return
	}
	var exists int
	_ = s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM friend_requests WHERE from_user = ? AND to_user = ? AND status = 0`,
		ai.UserID, req.UserID).Scan(&exists)
	if exists == 0 {
		if _, err := s.db.ExecContext(ctx, `INSERT INTO friend_requests (from_user, to_user) VALUES (?, ?)`, ai.UserID, req.UserID); err != nil {
			s.internal(w, err)
			return
		}
	}
	s.ok(w, map[string]any{"status": "pending"})
}

// action = accept / reject（收到的邀請）或 cancel（我送出的邀請）
func (s *Server) handleRespondFriendRequest(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	id, ok := parseID(r.PathValue("id"))
	action := r.PathValue("action")
	if !ok || (action != "accept" && action != "reject" && action != "cancel") {
		s.fail(w, errBadRequest)
		return
	}
	var from, to int64
	err := s.db.QueryRowContext(ctx, `SELECT from_user, to_user FROM friend_requests WHERE id = ? AND status = 0`, id).Scan(&from, &to)
	if errors.Is(err, sql.ErrNoRows) {
		s.fail(w, errNotFound)
		return
	}
	if err != nil {
		s.internal(w, err)
		return
	}
	switch action {
	case "accept", "reject":
		if to != ai.UserID {
			s.fail(w, errForbidden)
			return
		}
	case "cancel":
		if from != ai.UserID {
			s.fail(w, errForbidden)
			return
		}
	}
	if action == "accept" {
		if e := s.checkFriendLimit(ctx, from, to); e != nil {
			s.fail(w, *e)
			return
		}
		if err := s.makeFriends(ctx, from, to); err != nil {
			s.internal(w, err)
			return
		}
		s.ok(w, nil)
		return
	}
	st := 2
	if action == "cancel" {
		st = 3
	}
	if _, err := s.db.ExecContext(ctx, `UPDATE friend_requests SET status = ? WHERE id = ? AND status = 0`, st, id); err != nil {
		s.internal(w, err)
		return
	}
	s.ok(w, nil)
}
