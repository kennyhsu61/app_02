package server

import (
	"context"
	"net/http"
	"sort"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"
)

// 對話代碼：
//   g:<群組ID>        群組訊息（群組成員可讀寫）
//   u:<小ID>:<大ID>   好友私訊（雙方可讀；需仍為好友才能發送）
// APP 以輪詢（after=最後一筆 ID）取得新訊息。

type convKind int

const (
	convInvalid convKind = iota
	convGroup
	convDirect
)

type convRef struct {
	Key   string
	Kind  convKind
	Group int64
	A, B  int64
}

func parseConv(k string) convRef {
	parts := strings.Split(k, ":")
	switch {
	case len(parts) == 2 && parts[0] == "g":
		if id, ok := parseID(parts[1]); ok {
			return convRef{Key: k, Kind: convGroup, Group: id}
		}
	case len(parts) == 3 && parts[0] == "u":
		a, ok1 := parseID(parts[1])
		b, ok2 := parseID(parts[2])
		if ok1 && ok2 && a < b {
			return convRef{Key: k, Kind: convDirect, A: a, B: b}
		}
	}
	return convRef{}
}

func directKey(a, b int64) string {
	if a > b {
		a, b = b, a
	}
	return "u:" + itoa(a) + ":" + itoa(b)
}

// canAccess：讀取權限；forWrite 時私訊需仍為好友
func (s *Server) canAccess(ctx context.Context, c convRef, uid int64, forWrite bool) (bool, error) {
	switch c.Kind {
	case convGroup:
		member, _, err := s.groupRole(ctx, c.Group, uid)
		return member, err
	case convDirect:
		if uid != c.A && uid != c.B {
			return false, nil
		}
		if !forWrite {
			return true, nil
		}
		other := c.A
		if other == uid {
			other = c.B
		}
		return s.isFriend(ctx, uid, other)
	}
	return false, nil
}

type messageDTO struct {
	ID        int64     `json:"id"`
	Conv      string    `json:"conv"`
	Sender    userBrief `json:"sender"`
	Content   string    `json:"content"`
	CreatedAt time.Time `json:"created_at"`
}

type conversationDTO struct {
	Conv     string      `json:"conv"`
	Kind     string      `json:"kind"` // group / direct
	Title    string      `json:"title"`
	GroupID  int64       `json:"group_id,omitempty"`
	Peer     *userBrief  `json:"peer,omitempty"`
	Last     *messageDTO `json:"last"`
	Unread   int         `json:"unread"`
	sortTime time.Time
}

// conversations 列出群組對話（全部）與有訊息的好友私訊
func (s *Server) conversations(ctx context.Context, uid int64) ([]*conversationDTO, error) {
	byKey := map[string]*conversationDTO{}
	keys := []string{}

	rows, err := s.db.QueryContext(ctx,
		`SELECT g.id, g.name, g.created_at FROM user_groups g JOIN group_members m ON m.group_id = g.id AND m.user_id = ?`, uid)
	if err != nil {
		return nil, err
	}
	for rows.Next() {
		var id int64
		var name string
		var created time.Time
		if err := rows.Scan(&id, &name, &created); err != nil {
			rows.Close()
			return nil, err
		}
		k := "g:" + itoa(id)
		byKey[k] = &conversationDTO{Conv: k, Kind: "group", Title: name, GroupID: id, sortTime: created}
		keys = append(keys, k)
	}
	rows.Close()

	// 私訊：目前的好友
	rows, err = s.db.QueryContext(ctx,
		`SELECT u.id, u.account, u.nickname FROM users u WHERE u.id IN (
		     SELECT friend_id FROM friendships WHERE user_id = ?
		 )`, uid)
	if err != nil {
		return nil, err
	}
	peers := map[string]*userBrief{}
	for rows.Next() {
		u := &userBrief{}
		if err := rows.Scan(&u.ID, &u.Account, &u.Nickname); err != nil {
			rows.Close()
			return nil, err
		}
		peers[directKey(uid, u.ID)] = u
	}
	rows.Close()
	for k := range peers {
		keys = append(keys, k)
	}
	if len(keys) == 0 {
		return []*conversationDTO{}, nil
	}

	ph := strings.TrimSuffix(strings.Repeat("?,", len(keys)), ",")
	args := make([]any, 0, len(keys)+2)
	for _, k := range keys {
		args = append(args, k)
	}
	// 每個對話最後一則訊息
	rows, err = s.db.QueryContext(ctx,
		`SELECT m.id, m.conv, m.sender_id, u.account, u.nickname, m.content, m.created_at
		   FROM messages m JOIN users u ON u.id = m.sender_id
		  WHERE m.id IN (SELECT MAX(id) FROM messages WHERE conv IN (`+ph+`) GROUP BY conv)`, args...)
	if err != nil {
		return nil, err
	}
	for rows.Next() {
		m := &messageDTO{}
		if err := rows.Scan(&m.ID, &m.Conv, &m.Sender.ID, &m.Sender.Account, &m.Sender.Nickname, &m.Content, &m.CreatedAt); err != nil {
			rows.Close()
			return nil, err
		}
		c := byKey[m.Conv]
		if c == nil {
			p := peers[m.Conv]
			if p == nil {
				continue
			}
			c = &conversationDTO{Conv: m.Conv, Kind: "direct", Title: displayName(*p), Peer: p}
			byKey[m.Conv] = c
		}
		c.Last = m
		c.sortTime = m.CreatedAt
	}
	rows.Close()

	// 未讀數（不含自己發的）
	uargs := append([]any{uid}, args...)
	uargs = append(uargs, uid)
	rows, err = s.db.QueryContext(ctx,
		`SELECT m.conv, COUNT(*) FROM messages m
		   LEFT JOIN conversation_reads cr ON cr.user_id = ? AND cr.conv = m.conv
		  WHERE m.conv IN (`+ph+`) AND m.id > COALESCE(cr.last_read_id, 0) AND m.sender_id <> ?
		  GROUP BY m.conv`, uargs...)
	if err != nil {
		return nil, err
	}
	for rows.Next() {
		var k string
		var n int
		if rows.Scan(&k, &n) == nil {
			if c := byKey[k]; c != nil {
				c.Unread = n
			}
		}
	}
	rows.Close()

	out := make([]*conversationDTO, 0, len(byKey))
	for _, c := range byKey {
		out = append(out, c)
	}
	sort.Slice(out, func(i, j int) bool { return out[i].sortTime.After(out[j].sortTime) })
	return out, nil
}

func displayName(u userBrief) string {
	if u.Nickname != "" {
		return u.Nickname
	}
	return u.Account
}

func (s *Server) handleListConversations(w http.ResponseWriter, r *http.Request) {
	items, err := s.conversations(r.Context(), authFrom(r.Context()).UserID)
	if err != nil {
		s.internal(w, err)
		return
	}
	s.ok(w, map[string]any{"items": items})
}

// 背景通知用：未讀總數與有未讀的對話
func (s *Server) handleUnread(w http.ResponseWriter, r *http.Request) {
	items, err := s.conversations(r.Context(), authFrom(r.Context()).UserID)
	if err != nil {
		s.internal(w, err)
		return
	}
	total := 0
	unread := []*conversationDTO{}
	for _, c := range items {
		if c.Unread > 0 {
			total += c.Unread
			unread = append(unread, c)
		}
	}
	s.ok(w, map[string]any{"total": total, "items": unread})
}

// GET /messages?conv=g:1&after=<id>（較新）或 &before=<id>（較舊），limit 預設 50
func (s *Server) handleListMessages(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	q := r.URL.Query()
	c := parseConv(q.Get("conv"))
	if c.Kind == convInvalid {
		s.fail(w, errBadRequest)
		return
	}
	ok, err := s.canAccess(ctx, c, ai.UserID, false)
	if err != nil {
		s.internal(w, err)
		return
	}
	if !ok {
		s.fail(w, errNotFound)
		return
	}
	limit, _ := strconv.Atoi(q.Get("limit"))
	if limit <= 0 || limit > 100 {
		limit = 50
	}
	after, _ := strconv.ParseInt(q.Get("after"), 10, 64)
	before, _ := strconv.ParseInt(q.Get("before"), 10, 64)
	base := `SELECT m.id, m.conv, m.sender_id, u.account, u.nickname, m.content, m.created_at
	           FROM messages m JOIN users u ON u.id = m.sender_id WHERE m.conv = ?`
	var query string
	args := []any{c.Key}
	switch {
	case after > 0:
		query = base + ` AND m.id > ? ORDER BY m.id ASC LIMIT ?`
		args = append(args, after, limit)
	case before > 0:
		query = base + ` AND m.id < ? ORDER BY m.id DESC LIMIT ?`
		args = append(args, before, limit)
	default:
		query = base + ` ORDER BY m.id DESC LIMIT ?`
		args = append(args, limit)
	}
	rows, err := s.db.QueryContext(ctx, query, args...)
	if err != nil {
		s.internal(w, err)
		return
	}
	defer rows.Close()
	items := []messageDTO{}
	for rows.Next() {
		var m messageDTO
		if err := rows.Scan(&m.ID, &m.Conv, &m.Sender.ID, &m.Sender.Account, &m.Sender.Nickname, &m.Content, &m.CreatedAt); err != nil {
			s.internal(w, err)
			return
		}
		items = append(items, m)
	}
	// 一律以舊 → 新回傳
	if after == 0 {
		for i, j := 0, len(items)-1; i < j; i, j = i+1, j-1 {
			items[i], items[j] = items[j], items[i]
		}
	}
	s.ok(w, map[string]any{"items": items})
}

type sendMessageReq struct {
	Conv    string `json:"conv"`
	PeerID  int64  `json:"peer_id"` // 私訊可只給對方 ID，由後端組出 conv
	Content string `json:"content"`
}

func (s *Server) handleSendMessage(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	if e := s.rateLimit(ctx, "rl:msg:user:"+itoa(ai.UserID), s.cfg.Social.MessagesPerUserMin, time.Minute); e != nil {
		s.fail(w, *e)
		return
	}
	var req sendMessageReq
	if err := decodeJSON(w, r, &req); err != nil {
		s.fail(w, errBadRequest)
		return
	}
	if req.Conv == "" && req.PeerID > 0 && req.PeerID != ai.UserID {
		req.Conv = directKey(ai.UserID, req.PeerID)
	}
	c := parseConv(req.Conv)
	content := strings.TrimSpace(req.Content)
	if c.Kind == convInvalid || content == "" {
		s.fail(w, errBadRequest)
		return
	}
	if utf8.RuneCountInString(content) > 1000 {
		s.fail(w, badRequest("訊息最多 1000 個字"))
		return
	}
	ok, err := s.canAccess(ctx, c, ai.UserID, true)
	if err != nil {
		s.internal(w, err)
		return
	}
	if !ok {
		if c.Kind == convDirect {
			s.fail(w, apiError{http.StatusForbidden, CodeNotFriend, "對方已不是你的好友，無法傳送訊息", 0})
		} else {
			s.fail(w, errNotFound)
		}
		return
	}
	res, err := s.db.ExecContext(ctx, `INSERT INTO messages (conv, sender_id, content) VALUES (?, ?, ?)`, c.Key, ai.UserID, content)
	if err != nil {
		s.internal(w, err)
		return
	}
	id, _ := res.LastInsertId()
	s.markRead(ctx, ai.UserID, c.Key, id)
	m := messageDTO{ID: id, Conv: c.Key, Content: content, CreatedAt: time.Now().UTC()}
	_ = s.db.QueryRowContext(ctx, `SELECT id, account, nickname FROM users WHERE id = ?`, ai.UserID).
		Scan(&m.Sender.ID, &m.Sender.Account, &m.Sender.Nickname)
	s.ok(w, m)
}

func (s *Server) markRead(ctx context.Context, uid int64, conv string, lastID int64) {
	_, err := s.db.ExecContext(ctx,
		`INSERT INTO conversation_reads (user_id, conv, last_read_id) VALUES (?, ?, ?)
		 ON DUPLICATE KEY UPDATE last_read_id = GREATEST(last_read_id, VALUES(last_read_id))`, uid, conv, lastID)
	if err != nil {
		s.log.Warn("mark read", "err", err)
	}
}

type markReadReq struct {
	Conv   string `json:"conv"`
	LastID int64  `json:"last_id"`
}

func (s *Server) handleMarkRead(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	var req markReadReq
	if err := decodeJSON(w, r, &req); err != nil || req.LastID <= 0 {
		s.fail(w, errBadRequest)
		return
	}
	c := parseConv(req.Conv)
	if c.Kind == convInvalid {
		s.fail(w, errBadRequest)
		return
	}
	ok, err := s.canAccess(ctx, c, ai.UserID, false)
	if err != nil {
		s.internal(w, err)
		return
	}
	if !ok {
		s.fail(w, errNotFound)
		return
	}
	s.markRead(ctx, ai.UserID, c.Key, req.LastID)
	s.ok(w, nil)
}
