package server

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"time"
)

// ==========================================================
//  管理後台 API（/api/v1/admin/*）
//  用 APP 會員帳號登入，帳號需在 admin_users 內；所有異動寫入 admin_audit
// ==========================================================

type adminCtxKey struct{}

type adminInfo struct {
	UserID int64
	Role   string
}

// adminOnly 必須放在 s.auth 內層：s.auth(s.adminOnly(h))
func (s *Server) adminOnly(h http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		ctx, ai := r.Context(), authFrom(r.Context())
		var role string
		err := s.db.QueryRowContext(ctx, `SELECT role FROM admin_users WHERE user_id = ?`, ai.UserID).Scan(&role)
		if errors.Is(err, sql.ErrNoRows) {
			s.fail(w, apiError{http.StatusForbidden, CodeForbidden, "此帳號沒有管理權限", 0})
			return
		}
		if err != nil {
			s.internal(w, err)
			return
		}
		if e := s.rateLimit(ctx, "rl:admin:user:"+itoa(ai.UserID), 300, time.Minute); e != nil {
			s.fail(w, *e)
			return
		}
		h(w, r.WithContext(context.WithValue(ctx, adminCtxKey{}, adminInfo{ai.UserID, role})))
	}
}

func adminFrom(ctx context.Context) adminInfo { v, _ := ctx.Value(adminCtxKey{}).(adminInfo); return v }

func (s *Server) audit(r *http.Request, action, targetType string, targetID int64, detail string) {
	ad := adminFrom(r.Context())
	if _, err := s.db.ExecContext(context.Background(),
		`INSERT INTO admin_audit (admin_id, action, target_type, target_id, detail, ip) VALUES (?, ?, ?, ?, ?, ?)`,
		ad.UserID, action, targetType, targetID, truncate(detail, 500), s.clientIP(r)); err != nil {
		s.log.Error("admin audit", "err", err)
	}
}

func pathID(r *http.Request, name string) (int64, bool) { return parseID(r.PathValue(name)) }

func pageArgs(r *http.Request) (limit, offset int) {
	p, _ := strconv.Atoi(r.URL.Query().Get("page"))
	if p < 1 {
		p = 1
	}
	return 30, (p - 1) * 30
}

func nullTime(t sql.NullTime) *time.Time {
	if t.Valid {
		return &t.Time
	}
	return nil
}

var sprintf = fmt.Sprintf

// ---------- 活躍會員（每天一個 Redis Set，保留 400 天） ----------

var activeSeen sync.Map // uid -> 已記錄的日期，避免每個請求都寫 Redis

func (s *Server) markActive(ctx context.Context, uid int64) {
	day := time.Now().In(taipei).Format("20060102")
	if v, ok := activeSeen.Load(uid); ok && v.(string) == day {
		return
	}
	k := s.key("dau", day)
	pipe := s.rdb.Pipeline()
	pipe.SAdd(ctx, k, uid)
	pipe.Expire(ctx, k, 400*24*time.Hour)
	if _, err := pipe.Exec(ctx); err == nil {
		activeSeen.Store(uid, day)
	}
}

// ---------- GET /admin/me ----------

func (s *Server) handleAdminMe(w http.ResponseWriter, r *http.Request) {
	ad := adminFrom(r.Context())
	var acct, nick string
	if err := s.db.QueryRowContext(r.Context(), `SELECT account, nickname FROM users WHERE id = ?`, ad.UserID).Scan(&acct, &nick); err != nil {
		s.internal(w, err)
		return
	}
	s.ok(w, map[string]any{"id": ad.UserID, "account": acct, "nickname": nick, "role": ad.Role})
}

// ---------- GET /admin/overview ----------

func (s *Server) handleAdminOverview(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	now := time.Now().In(taipei)
	today := time.Date(now.Year(), now.Month(), now.Day(), 0, 0, 0, 0, taipei)
	week := today.AddDate(0, 0, -int((today.Weekday()+6)%7)) // 本週一
	month := time.Date(now.Year(), now.Month(), 1, 0, 0, 0, 0, taipei)

	out := map[string]any{}
	q := func(key, query string, args ...any) error {
		var n sql.NullInt64
		if err := s.db.QueryRowContext(ctx, query, args...).Scan(&n); err != nil {
			return err
		}
		out[key] = n.Int64
		return nil
	}
	steps := []struct {
		key, sql string
		args     []any
	}{
		{"users_total", `SELECT COUNT(*) FROM users`, nil},
		{"users_blocked", `SELECT COUNT(*) FROM users WHERE status = 0`, nil},
		{"users_new_today", `SELECT COUNT(*) FROM users WHERE created_at >= ?`, []any{today.UTC()}},
		{"users_new_week", `SELECT COUNT(*) FROM users WHERE created_at >= ?`, []any{week.UTC()}},
		{"users_new_month", `SELECT COUNT(*) FROM users WHERE created_at >= ?`, []any{month.UTC()}},
		{"vip_total", `SELECT COUNT(*) FROM users WHERE vip_until > NOW(3)`, nil},
		{"vip_pending", `SELECT COUNT(*) FROM vip_requests WHERE status = 'pending'`, nil},
		{"vip_new_month", `SELECT COUNT(DISTINCT user_id) FROM vip_logs WHERE action = 'grant' AND created_at >= ?`, []any{month.UTC()}},
		{"groups_total", `SELECT COUNT(*) FROM user_groups`, nil},
		{"group_members_total", `SELECT COUNT(*) FROM group_members`, nil},
		{"shared_items_total", `SELECT COUNT(*) FROM shared_items`, nil},
		{"items_total", `SELECT COALESCE(SUM(item_count), 0) FROM users`, nil},
		{"items_reporting_users", `SELECT COUNT(*) FROM users WHERE item_count_at IS NOT NULL`, nil},
		{"reports_pending", `SELECT COUNT(*) FROM reports WHERE status = 'pending'`, nil},
		{"logins_today", `SELECT COUNT(*) FROM login_logs WHERE success = 1 AND method <> 'register' AND created_at >= ?`, []any{today.UTC()}},
	}
	for _, st := range steps {
		if err := q(st.key, st.sql, st.args...); err != nil {
			s.internal(w, err)
			return
		}
	}
	n, _ := s.rdb.SCard(ctx, s.key("dau", now.Format("20060102"))).Result()
	out["active_today"] = n
	s.ok(w, out)
}

// ---------- 會員 ----------

type adminUserRow struct {
	ID          int64      `json:"id"`
	Account     string     `json:"account"`
	Nickname    string     `json:"nickname"`
	Email       string     `json:"email"`
	Status      int        `json:"status"` // 1 正常 0 封鎖
	VIP         bool       `json:"vip"`
	VIPUntil    *time.Time `json:"vip_until"`
	VIPPending  bool       `json:"vip_pending"`
	Admin       bool       `json:"admin"`
	Groups      int        `json:"groups"`
	CreatedAt   time.Time  `json:"created_at"`
	LastLoginAt *time.Time `json:"last_login_at"`
}

const adminUserCols = `u.id, u.account, u.nickname, u.email, u.status, u.vip_until,
	EXISTS(SELECT 1 FROM vip_requests v WHERE v.user_id = u.id AND v.status = 'pending'),
	EXISTS(SELECT 1 FROM admin_users a WHERE a.user_id = u.id),
	(SELECT COUNT(*) FROM group_members m WHERE m.user_id = u.id),
	u.created_at, u.last_login_at`

func scanAdminUser(sc interface{ Scan(...any) error }) (adminUserRow, error) {
	var u adminUserRow
	var vu, ll sql.NullTime
	err := sc.Scan(&u.ID, &u.Account, &u.Nickname, &u.Email, &u.Status, &vu, &u.VIPPending, &u.Admin, &u.Groups, &u.CreatedAt, &ll)
	u.VIPUntil, u.LastLoginAt = nullTime(vu), nullTime(ll)
	u.VIP = vu.Valid && vu.Time.After(time.Now())
	return u, err
}

// GET /admin/users?q=&filter=all|vip|blocked|vip_pending|admin&page=
func (s *Server) handleAdminUsers(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	q := strings.TrimSpace(r.URL.Query().Get("q"))
	where, args := []string{"1=1"}, []any{}
	if q != "" {
		kw := "%" + strings.NewReplacer("%", `\%`, "_", `\_`).Replace(q) + "%"
		cond := "(u.account LIKE ? OR u.nickname LIKE ? OR u.email LIKE ?"
		args = append(args, kw, kw, kw)
		if id, err := strconv.ParseInt(q, 10, 64); err == nil {
			cond += " OR u.id = ?"
			args = append(args, id)
		}
		where = append(where, cond+")")
	}
	switch r.URL.Query().Get("filter") {
	case "vip":
		where = append(where, "u.vip_until > NOW(3)")
	case "blocked":
		where = append(where, "u.status = 0")
	case "vip_pending":
		where = append(where, "EXISTS(SELECT 1 FROM vip_requests v WHERE v.user_id = u.id AND v.status = 'pending')")
	case "admin":
		where = append(where, "EXISTS(SELECT 1 FROM admin_users a WHERE a.user_id = u.id)")
	}
	limit, offset := pageArgs(r)
	cond := strings.Join(where, " AND ")
	var total int
	if err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM users u WHERE `+cond, args...).Scan(&total); err != nil {
		s.internal(w, err)
		return
	}
	rows, err := s.db.QueryContext(ctx, `SELECT `+adminUserCols+` FROM users u WHERE `+cond+` ORDER BY u.id DESC LIMIT ? OFFSET ?`,
		append(args, limit, offset)...)
	if err != nil {
		s.internal(w, err)
		return
	}
	defer rows.Close()
	items := []adminUserRow{}
	for rows.Next() {
		u, err := scanAdminUser(rows)
		if err != nil {
			s.internal(w, err)
			return
		}
		items = append(items, u)
	}
	s.ok(w, map[string]any{"items": items, "total": total, "page_size": limit})
}

type adminGroupBrief struct {
	ID      int64  `json:"id"`
	Name    string `json:"name"`
	Owner   bool   `json:"owner"`
	Members int    `json:"members"`
}

type adminLogin struct {
	Method    string    `json:"method"`
	Success   bool      `json:"success"`
	Reason    string    `json:"reason"`
	IP        string    `json:"ip"`
	CreatedAt time.Time `json:"created_at"`
}

// GET /admin/users/{id}
func (s *Server) handleAdminUser(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	id, ok := pathID(r, "id")
	if !ok {
		s.fail(w, errBadRequest)
		return
	}
	u, err := scanAdminUser(s.db.QueryRowContext(ctx, `SELECT `+adminUserCols+` FROM users u WHERE u.id = ?`, id))
	if errors.Is(err, sql.ErrNoRows) {
		s.fail(w, errNotFound)
		return
	}
	if err != nil {
		s.internal(w, err)
		return
	}
	var (
		phone, regIP, lastIP, blockReason, note string
		blockedAt, itemAt                       sql.NullTime
		itemCount                               int
	)
	if err := s.db.QueryRowContext(ctx, `SELECT phone, register_ip, last_login_ip, blocked_at, block_reason, admin_note, item_count, item_count_at
		FROM users WHERE id = ?`, id).Scan(&phone, &regIP, &lastIP, &blockedAt, &blockReason, &note, &itemCount, &itemAt); err != nil {
		s.internal(w, err)
		return
	}
	count := func(q string, args ...any) int {
		var n int
		_ = s.db.QueryRowContext(ctx, q, args...).Scan(&n)
		return n
	}
	groups := []adminGroupBrief{}
	if rows, err := s.db.QueryContext(ctx, `SELECT g.id, g.name, g.owner_id = ?, (SELECT COUNT(*) FROM group_members x WHERE x.group_id = g.id)
		FROM group_members m JOIN user_groups g ON g.id = m.group_id WHERE m.user_id = ? ORDER BY g.id`, id, id); err == nil {
		for rows.Next() {
			var g adminGroupBrief
			if rows.Scan(&g.ID, &g.Name, &g.Owner, &g.Members) == nil {
				groups = append(groups, g)
			}
		}
		rows.Close()
	}
	logins := []adminLogin{}
	if rows, err := s.db.QueryContext(ctx, `SELECT method, success, reason, ip, created_at FROM login_logs
		WHERE user_id = ? ORDER BY id DESC LIMIT 15`, id); err == nil {
		for rows.Next() {
			var l adminLogin
			if rows.Scan(&l.Method, &l.Success, &l.Reason, &l.IP, &l.CreatedAt) == nil {
				logins = append(logins, l)
			}
		}
		rows.Close()
	}
	since := time.Now().AddDate(0, 0, -30)
	s.ok(w, map[string]any{
		"user": u, "phone": phone, "register_ip": regIP, "last_login_ip": lastIP,
		"blocked_at": nullTime(blockedAt), "block_reason": blockReason, "admin_note": note,
		"item_count": itemCount, "item_count_at": nullTime(itemAt),
		"friends":         count(`SELECT COUNT(*) FROM friendships WHERE user_id = ?`, id),
		"shared_items":    count(`SELECT COUNT(*) FROM shared_items WHERE owner_id = ?`, id),
		"logins_30d":      count(`SELECT COUNT(*) FROM login_logs WHERE user_id = ? AND success = 1 AND method <> 'register' AND created_at >= ?`, id, since),
		"reports_by":      count(`SELECT COUNT(*) FROM reports WHERE reporter_id = ?`, id),
		"reports_against": count(`SELECT COUNT(*) FROM reports WHERE target_user_id = ?`, id),
		"groups":          groups,
		"recent_logins":   logins,
	})
}

type adminVIPReq struct {
	Days   int  `json:"days"` // 0 = 永久
	Revoke bool `json:"revoke"`
}

// POST /admin/users/{id}/vip
func (s *Server) handleAdminSetVIP(w http.ResponseWriter, r *http.Request) {
	id, ok := pathID(r, "id")
	var req adminVIPReq
	if !ok || decodeJSON(w, r, &req) != nil || req.Days < 0 || req.Days > 3650 {
		s.fail(w, errBadRequest)
		return
	}
	if err := s.setVIP(r.Context(), id, req.Days, req.Revoke, adminFrom(r.Context()).UserID); err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			s.fail(w, errNotFound)
			return
		}
		s.internal(w, err)
		return
	}
	if req.Revoke {
		s.audit(r, "vip_revoke", "user", id, "")
	} else {
		s.audit(r, "vip_grant", "user", id, "days="+strconv.Itoa(req.Days))
	}
	s.ok(w, nil)
}

// setVIP 給予（days=0 永久）或取消 VIP，並寫 vip_logs、結束待審申請
func (s *Server) setVIP(ctx context.Context, uid int64, days int, revoke bool, adminID int64) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	var until any
	action := "revoke"
	if !revoke {
		t := time.Date(2099, 12, 31, 0, 0, 0, 0, time.UTC)
		if days > 0 {
			t = time.Now().UTC().AddDate(0, 0, days)
		}
		until, action = t, "grant"
	}
	res, err := tx.ExecContext(ctx, `UPDATE users SET vip_until = ? WHERE id = ?`, until, uid)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		var x int
		if err := tx.QueryRowContext(ctx, `SELECT 1 FROM users WHERE id = ?`, uid).Scan(&x); err != nil {
			return err
		}
	}
	if _, err := tx.ExecContext(ctx, `INSERT INTO vip_logs (user_id, action, vip_until, admin_id) VALUES (?, ?, ?, ?)`, uid, action, until, adminID); err != nil {
		return err
	}
	if !revoke {
		if _, err := tx.ExecContext(ctx, `UPDATE vip_requests SET status = 'approved', reviewed_at = NOW(3) WHERE user_id = ? AND status = 'pending'`, uid); err != nil {
			return err
		}
	}
	return tx.Commit()
}

type adminBlockReq struct {
	Blocked bool   `json:"blocked"`
	Reason  string `json:"reason"`
}

// POST /admin/users/{id}/block：封鎖時撤銷所有登入，並停用指紋登入
func (s *Server) handleAdminBlock(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	id, ok := pathID(r, "id")
	var req adminBlockReq
	if !ok || decodeJSON(w, r, &req) != nil || !textOK(req.Reason, 200) {
		s.fail(w, errBadRequest)
		return
	}
	req.Reason = strings.TrimSpace(req.Reason)
	if req.Blocked {
		if req.Reason == "" {
			s.fail(w, badRequest("請填寫封鎖原因"))
			return
		}
		var isAdmin bool
		_ = s.db.QueryRowContext(ctx, `SELECT EXISTS(SELECT 1 FROM admin_users WHERE user_id = ?)`, id).Scan(&isAdmin)
		if isAdmin {
			s.fail(w, badRequest("不能封鎖管理員帳號"))
			return
		}
		res, err := s.db.ExecContext(ctx, `UPDATE users SET status = 0, blocked_at = NOW(3), block_reason = ? WHERE id = ?`, req.Reason, id)
		if err != nil {
			s.internal(w, err)
			return
		}
		if n, _ := res.RowsAffected(); n == 0 {
			s.fail(w, errNotFound)
			return
		}
		rows, err := s.db.QueryContext(ctx, `SELECT session_id FROM user_sessions WHERE user_id = ? AND revoked_at IS NULL`, id)
		if err == nil {
			var sids []string
			for rows.Next() {
				var sid string
				if rows.Scan(&sid) == nil {
					sids = append(sids, sid)
				}
			}
			rows.Close()
			for _, sid := range sids {
				s.revokeSession(ctx, sid, "blocked")
			}
		}
		s.audit(r, "block", "user", id, req.Reason)
	} else {
		res, err := s.db.ExecContext(ctx, `UPDATE users SET status = 1, blocked_at = NULL, block_reason = '' WHERE id = ?`, id)
		if err != nil {
			s.internal(w, err)
			return
		}
		if n, _ := res.RowsAffected(); n == 0 {
			s.fail(w, errNotFound)
			return
		}
		s.audit(r, "unblock", "user", id, req.Reason)
	}
	s.ok(w, nil)
}

type adminNoteReq struct {
	Note string `json:"note"`
}

// PUT /admin/users/{id}/note：管理員註記（會員看不到）
func (s *Server) handleAdminNote(w http.ResponseWriter, r *http.Request) {
	id, ok := pathID(r, "id")
	var req adminNoteReq
	if !ok || decodeJSON(w, r, &req) != nil || !textOK(req.Note, 500) {
		s.fail(w, errBadRequest)
		return
	}
	res, err := s.db.ExecContext(r.Context(), `UPDATE users SET admin_note = ? WHERE id = ?`, strings.TrimSpace(req.Note), id)
	if err != nil {
		s.internal(w, err)
		return
	}
	if n, _ := res.RowsAffected(); n == 0 {
		// 內容相同時 RowsAffected 也是 0，再確認會員是否存在
		var x int
		if s.db.QueryRowContext(r.Context(), `SELECT 1 FROM users WHERE id = ?`, id).Scan(&x) != nil {
			s.fail(w, errNotFound)
			return
		}
	}
	s.audit(r, "note", "user", id, req.Note)
	s.ok(w, nil)
}

type adminPasswordReq struct {
	Password string `json:"password"`
}

// POST /admin/users/{id}/password：管理員重設會員密碼。
// 會撤銷該會員所有登入（含指紋登入的 session）、解除登入失敗鎖定；
// 管理員帳號的密碼只有 super 能改。稽核紀錄不含密碼內容。
func (s *Server) handleAdminSetPassword(w http.ResponseWriter, r *http.Request) {
	ctx, ad := r.Context(), adminFrom(r.Context())
	id, ok := pathID(r, "id")
	var req adminPasswordReq
	if !ok || decodeJSON(w, r, &req) != nil || len(req.Password) > 64 {
		s.fail(w, errBadRequest)
		return
	}
	if e := s.rateLimit(ctx, "rl:admin:pw:"+itoa(ad.UserID), 20, time.Hour); e != nil {
		s.fail(w, *e)
		return
	}
	var acct string
	if err := s.db.QueryRowContext(ctx, `SELECT account FROM users WHERE id = ?`, id).Scan(&acct); err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			s.fail(w, errNotFound)
			return
		}
		s.internal(w, err)
		return
	}
	var isAdmin bool
	_ = s.db.QueryRowContext(ctx, `SELECT EXISTS(SELECT 1 FROM admin_users WHERE user_id = ?)`, id).Scan(&isAdmin)
	if isAdmin && ad.Role != "super" {
		s.fail(w, apiError{http.StatusForbidden, CodeForbidden, "只有最高管理員可以修改管理員帳號的密碼", 0})
		return
	}
	if !validatePassword(req.Password) {
		s.fail(w, apiError{http.StatusBadRequest, CodeInvalidPassword, "密碼需 8~64 碼，且同時包含英文字母與數字", 0})
		return
	}
	if strings.Contains(strings.ToLower(req.Password), acct) {
		s.fail(w, apiError{http.StatusBadRequest, CodeInvalidPassword, "密碼不可包含帳號", 0})
		return
	}
	nh, err := s.hashPassword(ctx, req.Password)
	if err != nil {
		s.internal(w, err)
		return
	}
	if _, err := s.db.ExecContext(ctx, `UPDATE users SET password_hash = ? WHERE id = ?`, nh, id); err != nil {
		s.internal(w, err)
		return
	}
	rows, err := s.db.QueryContext(ctx, `SELECT session_id FROM user_sessions WHERE user_id = ? AND revoked_at IS NULL`, id)
	revoked := 0
	if err == nil {
		var sids []string
		for rows.Next() {
			var sid string
			if rows.Scan(&sid) == nil {
				sids = append(sids, sid)
			}
		}
		rows.Close()
		for _, sid := range sids {
			s.revokeSession(ctx, sid, "admin_password_reset")
		}
		revoked = len(sids)
	}
	s.rdb.Del(ctx, s.key("lock", "acct", acct), s.key("fail:acct:"+acct))
	s.audit(r, "password_reset", "user", id, sprintf("%s，登出 %d 個裝置", acct, revoked))
	s.ok(w, map[string]int{"revoked_sessions": revoked})
}

// ---------- VIP 申請審核 ----------

type adminVIPRequestRow struct {
	ID         int64      `json:"id"`
	UserID     int64      `json:"user_id"`
	Account    string     `json:"account"`
	Nickname   string     `json:"nickname"`
	Note       string     `json:"note"`
	Status     string     `json:"status"`
	ReviewNote string     `json:"review_note"`
	CreatedAt  time.Time  `json:"created_at"`
	ReviewedAt *time.Time `json:"reviewed_at"`
}

// GET /admin/vip-requests?status=pending|approved|rejected|all&page=
func (s *Server) handleAdminVIPRequests(w http.ResponseWriter, r *http.Request) {
	st := r.URL.Query().Get("status")
	if st == "" {
		st = "pending"
	}
	cond, args := "1=1", []any{}
	if st != "all" {
		cond, args = "r.status = ?", []any{st}
	}
	limit, offset := pageArgs(r)
	rows, err := s.db.QueryContext(r.Context(), `SELECT r.id, r.user_id, u.account, u.nickname, r.note, r.status, r.review_note, r.created_at, r.reviewed_at
		FROM vip_requests r JOIN users u ON u.id = r.user_id WHERE `+cond+` ORDER BY r.id DESC LIMIT ? OFFSET ?`, append(args, limit, offset)...)
	if err != nil {
		s.internal(w, err)
		return
	}
	defer rows.Close()
	items := []adminVIPRequestRow{}
	for rows.Next() {
		var v adminVIPRequestRow
		var rv sql.NullTime
		if err := rows.Scan(&v.ID, &v.UserID, &v.Account, &v.Nickname, &v.Note, &v.Status, &v.ReviewNote, &v.CreatedAt, &rv); err != nil {
			s.internal(w, err)
			return
		}
		v.ReviewedAt = nullTime(rv)
		items = append(items, v)
	}
	s.ok(w, map[string]any{"items": items})
}

type adminReviewVIPReq struct {
	Approve bool   `json:"approve"`
	Days    int    `json:"days"`
	Note    string `json:"note"`
}

// POST /admin/vip-requests/{id}
func (s *Server) handleAdminReviewVIP(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	id, ok := pathID(r, "id")
	var req adminReviewVIPReq
	if !ok || decodeJSON(w, r, &req) != nil || req.Days < 0 || req.Days > 3650 || !textOK(req.Note, 200) {
		s.fail(w, errBadRequest)
		return
	}
	var uid int64
	var st string
	err := s.db.QueryRowContext(ctx, `SELECT user_id, status FROM vip_requests WHERE id = ?`, id).Scan(&uid, &st)
	if errors.Is(err, sql.ErrNoRows) {
		s.fail(w, errNotFound)
		return
	}
	if err != nil {
		s.internal(w, err)
		return
	}
	if st != "pending" {
		s.fail(w, badRequest("此申請已審核過"))
		return
	}
	if req.Approve {
		if err := s.setVIP(ctx, uid, req.Days, false, adminFrom(ctx).UserID); err != nil {
			s.internal(w, err)
			return
		}
		_, _ = s.db.ExecContext(ctx, `UPDATE vip_requests SET review_note = ? WHERE id = ?`, strings.TrimSpace(req.Note), id)
		s.audit(r, "vip_approve", "user", uid, "days="+strconv.Itoa(req.Days))
	} else {
		if _, err := s.db.ExecContext(ctx, `UPDATE vip_requests SET status = 'rejected', review_note = ?, reviewed_at = NOW(3) WHERE id = ?`,
			strings.TrimSpace(req.Note), id); err != nil {
			s.internal(w, err)
			return
		}
		s.audit(r, "vip_reject", "user", uid, req.Note)
	}
	s.ok(w, nil)
}

// ---------- 群組 ----------

type adminGroupRow struct {
	ID          int64     `json:"id"`
	Name        string    `json:"name"`
	Kind        string    `json:"kind"`
	OwnerID     int64     `json:"owner_id"`
	Owner       string    `json:"owner"`
	Members     int       `json:"members"`
	SharedItems int       `json:"shared_items"`
	Events      int       `json:"events"`
	CreatedAt   time.Time `json:"created_at"`
}

const adminGroupCols = `g.id, g.name, g.kind, g.owner_id, u.account,
	(SELECT COUNT(*) FROM group_members m WHERE m.group_id = g.id),
	(SELECT COUNT(*) FROM shared_item_groups x WHERE x.group_id = g.id),
	(SELECT COUNT(*) FROM group_events e WHERE e.group_id = g.id),
	g.created_at`

func scanAdminGroup(sc interface{ Scan(...any) error }) (adminGroupRow, error) {
	var g adminGroupRow
	err := sc.Scan(&g.ID, &g.Name, &g.Kind, &g.OwnerID, &g.Owner, &g.Members, &g.SharedItems, &g.Events, &g.CreatedAt)
	return g, err
}

// GET /admin/groups?q=&page=（q 可搜群組名稱或建立者帳號）
func (s *Server) handleAdminGroups(w http.ResponseWriter, r *http.Request) {
	q := strings.TrimSpace(r.URL.Query().Get("q"))
	cond, args := "1=1", []any{}
	if q != "" {
		kw := "%" + strings.NewReplacer("%", `\%`, "_", `\_`).Replace(q) + "%"
		cond, args = "(g.name LIKE ? OR u.account LIKE ?)", []any{kw, kw}
	}
	limit, offset := pageArgs(r)
	var total int
	if err := s.db.QueryRowContext(r.Context(), `SELECT COUNT(*) FROM user_groups g JOIN users u ON u.id = g.owner_id WHERE `+cond, args...).Scan(&total); err != nil {
		s.internal(w, err)
		return
	}
	rows, err := s.db.QueryContext(r.Context(), `SELECT `+adminGroupCols+` FROM user_groups g JOIN users u ON u.id = g.owner_id
		WHERE `+cond+` ORDER BY g.id DESC LIMIT ? OFFSET ?`, append(args, limit, offset)...)
	if err != nil {
		s.internal(w, err)
		return
	}
	defer rows.Close()
	items := []adminGroupRow{}
	for rows.Next() {
		g, err := scanAdminGroup(rows)
		if err != nil {
			s.internal(w, err)
			return
		}
		items = append(items, g)
	}
	s.ok(w, map[string]any{"items": items, "total": total, "page_size": limit})
}

// GET /admin/groups/{id}
func (s *Server) handleAdminGroup(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	id, ok := pathID(r, "id")
	if !ok {
		s.fail(w, errBadRequest)
		return
	}
	g, err := scanAdminGroup(s.db.QueryRowContext(ctx, `SELECT `+adminGroupCols+` FROM user_groups g JOIN users u ON u.id = g.owner_id WHERE g.id = ?`, id))
	if errors.Is(err, sql.ErrNoRows) {
		s.fail(w, errNotFound)
		return
	}
	if err != nil {
		s.internal(w, err)
		return
	}
	type member struct {
		ID       int64     `json:"id"`
		Account  string    `json:"account"`
		Nickname string    `json:"nickname"`
		Status   int       `json:"status"`
		JoinedAt time.Time `json:"joined_at"`
	}
	members := []member{}
	rows, err := s.db.QueryContext(ctx, `SELECT u.id, u.account, u.nickname, u.status, m.joined_at FROM group_members m JOIN users u ON u.id = m.user_id
		WHERE m.group_id = ? ORDER BY m.joined_at`, id)
	if err != nil {
		s.internal(w, err)
		return
	}
	defer rows.Close()
	for rows.Next() {
		var m member
		if err := rows.Scan(&m.ID, &m.Account, &m.Nickname, &m.Status, &m.JoinedAt); err != nil {
			s.internal(w, err)
			return
		}
		members = append(members, m)
	}
	var msgs int
	_ = s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM messages WHERE conv = ?`, "g:"+itoa(id)).Scan(&msgs)
	s.ok(w, map[string]any{"group": g, "members": members, "messages": msgs})
}

// ---------- 統計 ----------

type statBucket struct {
	Key          string `json:"key"` // 日：2026-12-22；週：該週一日期；月：2026-12
	NewUsers     int    `json:"new_users"`
	Logins       int    `json:"logins"`        // 登入次數（帳密 + 指紋，不含註冊）
	LoginUsers   int    `json:"login_users"`   // 登入的會員數
	RepeatLogins int    `json:"repeat_logins"` // 同一期間登入 2 次以上的會員數
	Active       int    `json:"active"`        // 有使用 APP 的會員數
	Returning    int    `json:"returning"`     // 期間內有 2 天以上使用 APP 的會員數（週 / 月）
	NewVIP       int    `json:"new_vip"`
}

// GET /admin/stats?period=day|week|month
func (s *Server) handleAdminStats(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	period := r.URL.Query().Get("period")
	now := time.Now().In(taipei)
	today := time.Date(now.Year(), now.Month(), now.Day(), 0, 0, 0, 0, taipei)
	var (
		starts []time.Time // 每個區間的開始（台灣時間）
		next   func(time.Time) time.Time
		keyFmt string
		keySQL string
	)
	tz := "CONVERT_TZ(%s, '+00:00', '+08:00')"
	switch period {
	case "week":
		monday := today.AddDate(0, 0, -int((today.Weekday()+6)%7))
		for i := 11; i >= 0; i-- {
			starts = append(starts, monday.AddDate(0, 0, -7*i))
		}
		next = func(t time.Time) time.Time { return t.AddDate(0, 0, 7) }
		keyFmt, keySQL = "2006-01-02", "DATE_FORMAT(DATE_SUB(DATE(%[1]s), INTERVAL WEEKDAY(%[1]s) DAY), '%%Y-%%m-%%d')"
	case "month":
		first := time.Date(now.Year(), now.Month(), 1, 0, 0, 0, 0, taipei)
		for i := 11; i >= 0; i-- {
			starts = append(starts, first.AddDate(0, -i, 0))
		}
		next = func(t time.Time) time.Time { return t.AddDate(0, 1, 0) }
		keyFmt, keySQL = "2006-01", "DATE_FORMAT(%s, '%%Y-%%m')"
	default:
		period = "day"
		for i := 13; i >= 0; i-- {
			starts = append(starts, today.AddDate(0, 0, -i))
		}
		next = func(t time.Time) time.Time { return t.AddDate(0, 0, 1) }
		keyFmt, keySQL = "2006-01-02", "DATE_FORMAT(%s, '%%Y-%%m-%%d')"
	}
	from := starts[0].UTC()
	bucket := func(col string) string { return sprintf(keySQL, sprintf(tz, col)) }

	buckets := make([]statBucket, len(starts))
	idx := map[string]int{}
	for i, st := range starts {
		buckets[i].Key = st.Format(keyFmt)
		idx[buckets[i].Key] = i
	}
	run := func(q string, apply func(b *statBucket, vals []int)) error {
		rows, err := s.db.QueryContext(ctx, q, from)
		if err != nil {
			return err
		}
		defer rows.Close()
		cols, _ := rows.Columns()
		for rows.Next() {
			var k string
			vals := make([]int, len(cols)-1)
			ptrs := []any{&k}
			for i := range vals {
				ptrs = append(ptrs, &vals[i])
			}
			if err := rows.Scan(ptrs...); err != nil {
				return err
			}
			if i, ok := idx[k]; ok {
				apply(&buckets[i], vals)
			}
		}
		return rows.Err()
	}
	loginWhere := `success = 1 AND method <> 'register' AND user_id IS NOT NULL AND created_at >= ?`
	queries := []struct {
		q     string
		apply func(*statBucket, []int)
	}{
		{`SELECT ` + bucket("created_at") + ` k, COUNT(*) FROM users WHERE created_at >= ? GROUP BY k`,
			func(b *statBucket, v []int) { b.NewUsers = v[0] }},
		{`SELECT ` + bucket("created_at") + ` k, COUNT(*), COUNT(DISTINCT user_id) FROM login_logs WHERE ` + loginWhere + ` GROUP BY k`,
			func(b *statBucket, v []int) { b.Logins, b.LoginUsers = v[0], v[1] }},
		{`SELECT k, COUNT(*) FROM (SELECT ` + bucket("created_at") + ` k, user_id FROM login_logs WHERE ` + loginWhere +
			` GROUP BY k, user_id HAVING COUNT(*) >= 2) t GROUP BY k`,
			func(b *statBucket, v []int) { b.RepeatLogins = v[0] }},
		{`SELECT ` + bucket("created_at") + ` k, COUNT(DISTINCT user_id) FROM vip_logs WHERE action = 'grant' AND created_at >= ? GROUP BY k`,
			func(b *statBucket, v []int) { b.NewVIP = v[0] }},
	}
	for _, q := range queries {
		if err := run(q.q, q.apply); err != nil {
			s.internal(w, err)
			return
		}
	}
	// 活躍 / 回訪：合併區間內每天的 Redis Set
	for i, st := range starts {
		end := next(st)
		days := map[string]int{}
		for d := st; d.Before(end) && !d.After(today); d = d.AddDate(0, 0, 1) {
			ids, err := s.rdb.SMembers(ctx, s.key("dau", d.Format("20060102"))).Result()
			if err != nil {
				continue
			}
			for _, id := range ids {
				days[id]++
			}
		}
		buckets[i].Active = len(days)
		if period != "day" {
			for _, n := range days {
				if n >= 2 {
					buckets[i].Returning++
				}
			}
		}
	}
	s.ok(w, map[string]any{"period": period, "buckets": buckets})
}

// ---------- 檢舉 / 申訴 ----------

type adminReportRow struct {
	ID           int64      `json:"id"`
	Kind         string     `json:"kind"`
	ReporterID   int64      `json:"reporter_id"`
	Reporter     string     `json:"reporter"`
	TargetType   string     `json:"target_type"`
	Target       string     `json:"target"`
	TargetUserID *int64     `json:"target_user_id"`
	TargetStatus *int       `json:"target_status"` // 對象會員目前狀態（1 正常 0 封鎖）
	Reason       string     `json:"reason"`
	Detail       string     `json:"detail"`
	Status       string     `json:"status"`
	AdminReply   string     `json:"admin_reply"`
	HandledBy    string     `json:"handled_by"`
	CreatedAt    time.Time  `json:"created_at"`
	HandledAt    *time.Time `json:"handled_at"`
}

// GET /admin/reports?status=pending|resolved|rejected|all&page=
func (s *Server) handleAdminReports(w http.ResponseWriter, r *http.Request) {
	st := r.URL.Query().Get("status")
	if st == "" {
		st = "pending"
	}
	cond, args := "1=1", []any{}
	if st != "all" {
		cond, args = "r.status = ?", []any{st}
	}
	limit, offset := pageArgs(r)
	rows, err := s.db.QueryContext(r.Context(), `SELECT r.id, r.kind, r.reporter_id, u.account, r.target_type, r.target, r.target_user_id, t.status,
			r.reason, r.detail, r.status, r.admin_reply, COALESCE(h.account, ''), r.created_at, r.handled_at
		FROM reports r JOIN users u ON u.id = r.reporter_id
		LEFT JOIN users t ON t.id = r.target_user_id
		LEFT JOIN users h ON h.id = r.handled_by
		WHERE `+cond+` ORDER BY r.id DESC LIMIT ? OFFSET ?`, append(args, limit, offset)...)
	if err != nil {
		s.internal(w, err)
		return
	}
	defer rows.Close()
	items := []adminReportRow{}
	for rows.Next() {
		var v adminReportRow
		var tu sql.NullInt64
		var ts sql.NullInt32
		var ha sql.NullTime
		if err := rows.Scan(&v.ID, &v.Kind, &v.ReporterID, &v.Reporter, &v.TargetType, &v.Target, &tu, &ts,
			&v.Reason, &v.Detail, &v.Status, &v.AdminReply, &v.HandledBy, &v.CreatedAt, &ha); err != nil {
			s.internal(w, err)
			return
		}
		if tu.Valid {
			v.TargetUserID = &tu.Int64
		}
		if ts.Valid {
			n := int(ts.Int32)
			v.TargetStatus = &n
		}
		v.HandledAt = nullTime(ha)
		items = append(items, v)
	}
	s.ok(w, map[string]any{"items": items})
}

type adminHandleReportReq struct {
	Status string `json:"status"` // resolved / rejected
	Reply  string `json:"reply"`  // 提出者看得到的處理說明
}

// POST /admin/reports/{id}
func (s *Server) handleAdminHandleReport(w http.ResponseWriter, r *http.Request) {
	id, ok := pathID(r, "id")
	var req adminHandleReportReq
	if !ok || decodeJSON(w, r, &req) != nil || (req.Status != "resolved" && req.Status != "rejected") || !textOK(req.Reply, 500) {
		s.fail(w, errBadRequest)
		return
	}
	res, err := s.db.ExecContext(r.Context(), `UPDATE reports SET status = ?, admin_reply = ?, handled_by = ?, handled_at = NOW(3) WHERE id = ?`,
		req.Status, strings.TrimSpace(req.Reply), adminFrom(r.Context()).UserID, id)
	if err != nil {
		s.internal(w, err)
		return
	}
	if n, _ := res.RowsAffected(); n == 0 {
		s.fail(w, errNotFound)
		return
	}
	s.audit(r, "report_"+req.Status, "report", id, req.Reply)
	s.ok(w, nil)
}

// ---------- 操作紀錄 ----------

// GET /admin/audit?page=
func (s *Server) handleAdminAudit(w http.ResponseWriter, r *http.Request) {
	limit, offset := pageArgs(r)
	rows, err := s.db.QueryContext(r.Context(), `SELECT a.id, COALESCE(u.account, CONCAT('#', a.admin_id)), a.action, a.target_type, a.target_id, a.detail, a.created_at
		FROM admin_audit a LEFT JOIN users u ON u.id = a.admin_id ORDER BY a.id DESC LIMIT ? OFFSET ?`, limit, offset)
	if err != nil {
		s.internal(w, err)
		return
	}
	defer rows.Close()
	type row struct {
		ID         int64     `json:"id"`
		Admin      string    `json:"admin"`
		Action     string    `json:"action"`
		TargetType string    `json:"target_type"`
		TargetID   int64     `json:"target_id"`
		Detail     string    `json:"detail"`
		CreatedAt  time.Time `json:"created_at"`
	}
	items := []row{}
	for rows.Next() {
		var a row
		if err := rows.Scan(&a.ID, &a.Admin, &a.Action, &a.TargetType, &a.TargetID, &a.Detail, &a.CreatedAt); err != nil {
			s.internal(w, err)
			return
		}
		items = append(items, a)
	}
	s.ok(w, map[string]any{"items": items})
}
