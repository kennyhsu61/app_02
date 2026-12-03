package server

import (
	"context"
	"database/sql"
	"errors"
	"net/http"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"
)

// 群組：建立者（owner）可改名、加入 / 移除成員、解散；成員可自行退出。
// 只能把「自己的好友」加入群組。

var groupKinds = map[string]bool{"family": true, "relatives": true, "friends": true, "other": true}

type groupDTO struct {
	ID          int64     `json:"id"`
	Name        string    `json:"name"`
	Kind        string    `json:"kind"`
	OwnerID     int64     `json:"owner_id"`
	IsOwner     bool      `json:"is_owner"`
	MemberCount int       `json:"member_count"`
	CreatedAt   time.Time `json:"created_at"`
}

type groupDetailDTO struct {
	groupDTO
	Members []userBrief `json:"members"`
}

// groupRole 回傳 (是否為成員, 建立者 ID)
func (s *Server) groupRole(ctx context.Context, gid, uid int64) (bool, int64, error) {
	var owner int64
	var member int
	err := s.db.QueryRowContext(ctx,
		`SELECT g.owner_id, (SELECT COUNT(*) FROM group_members m WHERE m.group_id = g.id AND m.user_id = ?)
		   FROM user_groups g WHERE g.id = ?`, uid, gid).Scan(&owner, &member)
	if errors.Is(err, sql.ErrNoRows) {
		return false, 0, nil
	}
	return member > 0, owner, err
}

func validGroupName(n string) bool {
	c := utf8.RuneCountInString(n)
	return c >= 1 && c <= 20
}

func (s *Server) handleListGroups(w http.ResponseWriter, r *http.Request) {
	ai := authFrom(r.Context())
	rows, err := s.db.QueryContext(r.Context(),
		`SELECT g.id, g.name, g.kind, g.owner_id, g.created_at,
		        (SELECT COUNT(*) FROM group_members x WHERE x.group_id = g.id)
		   FROM user_groups g JOIN group_members m ON m.group_id = g.id AND m.user_id = ?
		  ORDER BY g.kind = 'family' DESC, g.name`, ai.UserID)
	if err != nil {
		s.internal(w, err)
		return
	}
	defer rows.Close()
	items := []groupDTO{}
	for rows.Next() {
		var g groupDTO
		if err := rows.Scan(&g.ID, &g.Name, &g.Kind, &g.OwnerID, &g.CreatedAt, &g.MemberCount); err != nil {
			s.internal(w, err)
			return
		}
		g.IsOwner = g.OwnerID == ai.UserID
		items = append(items, g)
	}
	s.ok(w, map[string]any{"items": items})
}

type createGroupReq struct {
	Name      string  `json:"name"`
	Kind      string  `json:"kind"`
	MemberIDs []int64 `json:"member_ids"`
}

func (s *Server) handleCreateGroup(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	var req createGroupReq
	if err := decodeJSON(w, r, &req); err != nil {
		s.fail(w, errBadRequest)
		return
	}
	name := strings.TrimSpace(req.Name)
	if !validGroupName(name) {
		s.fail(w, badRequest("群組名稱需為 1~20 個字"))
		return
	}
	if req.Kind == "" {
		req.Kind = "other"
	}
	if !groupKinds[req.Kind] {
		s.fail(w, errBadRequest)
		return
	}
	var owned int
	if err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM user_groups WHERE owner_id = ?`, ai.UserID).Scan(&owned); err != nil {
		s.internal(w, err)
		return
	}
	if owned >= s.cfg.Social.MaxGroupsOwned {
		s.fail(w, limitReached("建立的群組已達上限 "+strconv.Itoa(s.cfg.Social.MaxGroupsOwned)+" 個"))
		return
	}
	members, e := s.filterFriends(ctx, ai.UserID, req.MemberIDs)
	if e != nil {
		s.fail(w, *e)
		return
	}
	if len(members)+1 > s.cfg.Social.MaxGroupMembers {
		s.fail(w, limitReached("群組人數上限 "+strconv.Itoa(s.cfg.Social.MaxGroupMembers)+" 人"))
		return
	}
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		s.internal(w, err)
		return
	}
	defer tx.Rollback()
	res, err := tx.ExecContext(ctx, `INSERT INTO user_groups (owner_id, name, kind) VALUES (?, ?, ?)`, ai.UserID, name, req.Kind)
	if err != nil {
		s.internal(w, err)
		return
	}
	gid, _ := res.LastInsertId()
	for _, uid := range append([]int64{ai.UserID}, members...) {
		if _, err := tx.ExecContext(ctx, `INSERT IGNORE INTO group_members (group_id, user_id) VALUES (?, ?)`, gid, uid); err != nil {
			s.internal(w, err)
			return
		}
	}
	if err := tx.Commit(); err != nil {
		s.internal(w, err)
		return
	}
	s.writeGroupDetail(w, ctx, gid, ai.UserID)
}

// filterFriends 確認 ids 全部都是 uid 的好友（去除重複與自己）
func (s *Server) filterFriends(ctx context.Context, uid int64, ids []int64) ([]int64, *apiError) {
	if len(ids) > 200 {
		e := errBadRequest
		return nil, &e
	}
	seen := map[int64]bool{uid: true}
	out := []int64{}
	for _, id := range ids {
		if seen[id] {
			continue
		}
		seen[id] = true
		fr, err := s.isFriend(ctx, uid, id)
		if err != nil {
			e := errInternal
			return nil, &e
		}
		if !fr {
			e := apiError{http.StatusBadRequest, CodeNotFriend, "只能把好友加入群組", 0}
			return nil, &e
		}
		out = append(out, id)
	}
	return out, nil
}

func (s *Server) writeGroupDetail(w http.ResponseWriter, ctx context.Context, gid, viewer int64) {
	var d groupDetailDTO
	err := s.db.QueryRowContext(ctx, `SELECT id, name, kind, owner_id, created_at FROM user_groups WHERE id = ?`, gid).
		Scan(&d.ID, &d.Name, &d.Kind, &d.OwnerID, &d.CreatedAt)
	if errors.Is(err, sql.ErrNoRows) {
		s.fail(w, errNotFound)
		return
	}
	if err != nil {
		s.internal(w, err)
		return
	}
	rows, err := s.db.QueryContext(ctx,
		`SELECT u.id, u.account, u.nickname FROM group_members m JOIN users u ON u.id = m.user_id
		  WHERE m.group_id = ? ORDER BY u.id = ? DESC, m.joined_at`, gid, d.OwnerID)
	if err != nil {
		s.internal(w, err)
		return
	}
	defer rows.Close()
	d.Members = []userBrief{}
	for rows.Next() {
		var u userBrief
		if err := rows.Scan(&u.ID, &u.Account, &u.Nickname); err != nil {
			s.internal(w, err)
			return
		}
		d.Members = append(d.Members, u)
	}
	d.IsOwner = d.OwnerID == viewer
	d.MemberCount = len(d.Members)
	s.ok(w, d)
}

func (s *Server) groupFromPath(w http.ResponseWriter, r *http.Request, needOwner bool) (int64, bool) {
	ctx, ai := r.Context(), authFrom(r.Context())
	gid, ok := parseID(r.PathValue("id"))
	if !ok {
		s.fail(w, errBadRequest)
		return 0, false
	}
	member, owner, err := s.groupRole(ctx, gid, ai.UserID)
	if err != nil {
		s.internal(w, err)
		return 0, false
	}
	if !member {
		s.fail(w, errNotFound)
		return 0, false
	}
	if needOwner && owner != ai.UserID {
		s.fail(w, apiError{http.StatusForbidden, CodeForbidden, "只有群組建立者可以執行此操作", 0})
		return 0, false
	}
	return gid, true
}

func (s *Server) handleGetGroup(w http.ResponseWriter, r *http.Request) {
	gid, ok := s.groupFromPath(w, r, false)
	if !ok {
		return
	}
	s.writeGroupDetail(w, r.Context(), gid, authFrom(r.Context()).UserID)
}

type updateGroupReq struct {
	Name *string `json:"name"`
	Kind *string `json:"kind"`
}

func (s *Server) handleUpdateGroup(w http.ResponseWriter, r *http.Request) {
	gid, ok := s.groupFromPath(w, r, true)
	if !ok {
		return
	}
	var req updateGroupReq
	if err := decodeJSON(w, r, &req); err != nil {
		s.fail(w, errBadRequest)
		return
	}
	ctx := r.Context()
	if req.Name != nil {
		n := strings.TrimSpace(*req.Name)
		if !validGroupName(n) {
			s.fail(w, badRequest("群組名稱需為 1~20 個字"))
			return
		}
		if _, err := s.db.ExecContext(ctx, `UPDATE user_groups SET name = ? WHERE id = ?`, n, gid); err != nil {
			s.internal(w, err)
			return
		}
	}
	if req.Kind != nil {
		if !groupKinds[*req.Kind] {
			s.fail(w, errBadRequest)
			return
		}
		if _, err := s.db.ExecContext(ctx, `UPDATE user_groups SET kind = ? WHERE id = ?`, *req.Kind, gid); err != nil {
			s.internal(w, err)
			return
		}
	}
	s.writeGroupDetail(w, ctx, gid, authFrom(ctx).UserID)
}

// 解散群組：成員、共享關聯一併刪除（共享物品本身仍屬於原擁有者）；群組訊息也刪除
func (s *Server) handleDeleteGroup(w http.ResponseWriter, r *http.Request) {
	gid, ok := s.groupFromPath(w, r, true)
	if !ok {
		return
	}
	ctx := r.Context()
	conv := "g:" + itoa(gid)
	if _, err := s.db.ExecContext(ctx, `DELETE FROM user_groups WHERE id = ?`, gid); err != nil {
		s.internal(w, err)
		return
	}
	_, _ = s.db.ExecContext(ctx, `DELETE FROM messages WHERE conv = ?`, conv)
	_, _ = s.db.ExecContext(ctx, `DELETE FROM conversation_reads WHERE conv = ?`, conv)
	s.ok(w, nil)
}

type addMembersReq struct {
	UserIDs []int64 `json:"user_ids"`
}

func (s *Server) handleAddGroupMembers(w http.ResponseWriter, r *http.Request) {
	gid, ok := s.groupFromPath(w, r, true)
	if !ok {
		return
	}
	ctx, ai := r.Context(), authFrom(r.Context())
	var req addMembersReq
	if err := decodeJSON(w, r, &req); err != nil {
		s.fail(w, errBadRequest)
		return
	}
	ids, e := s.filterFriends(ctx, ai.UserID, req.UserIDs)
	if e != nil {
		s.fail(w, *e)
		return
	}
	var cnt int
	if err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM group_members WHERE group_id = ?`, gid).Scan(&cnt); err != nil {
		s.internal(w, err)
		return
	}
	if cnt+len(ids) > s.cfg.Social.MaxGroupMembers {
		s.fail(w, limitReached("群組人數上限 "+strconv.Itoa(s.cfg.Social.MaxGroupMembers)+" 人"))
		return
	}
	for _, id := range ids {
		if _, err := s.db.ExecContext(ctx, `INSERT IGNORE INTO group_members (group_id, user_id) VALUES (?, ?)`, gid, id); err != nil {
			s.internal(w, err)
			return
		}
	}
	s.writeGroupDetail(w, ctx, gid, ai.UserID)
}

// 建立者可移除他人；成員可移除自己（退出群組）。建立者不能退出，只能解散。
// 離開群組的人，他共享到此群組的物品會自動取消共享到此群組。
func (s *Server) handleRemoveGroupMember(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	gid, ok1 := parseID(r.PathValue("id"))
	uid, ok2 := parseID(r.PathValue("uid"))
	if !ok1 || !ok2 {
		s.fail(w, errBadRequest)
		return
	}
	member, owner, err := s.groupRole(ctx, gid, ai.UserID)
	if err != nil {
		s.internal(w, err)
		return
	}
	if !member {
		s.fail(w, errNotFound)
		return
	}
	if uid == owner {
		s.fail(w, badRequest("建立者不能退出群組，如不再使用請解散群組"))
		return
	}
	if uid != ai.UserID && owner != ai.UserID {
		s.fail(w, apiError{http.StatusForbidden, CodeForbidden, "只有群組建立者可以移除成員", 0})
		return
	}
	if _, err := s.db.ExecContext(ctx, `DELETE FROM group_members WHERE group_id = ? AND user_id = ?`, gid, uid); err != nil {
		s.internal(w, err)
		return
	}
	_, _ = s.db.ExecContext(ctx,
		`DELETE sig FROM shared_item_groups sig JOIN shared_items si ON si.id = sig.item_id
		  WHERE sig.group_id = ? AND si.owner_id = ?`, gid, uid)
	_, _ = s.db.ExecContext(ctx, `DELETE FROM conversation_reads WHERE user_id = ? AND conv = ?`, uid, "g:"+itoa(gid))
	if uid == ai.UserID {
		s.ok(w, nil)
		return
	}
	s.writeGroupDetail(w, ctx, gid, ai.UserID)
}
