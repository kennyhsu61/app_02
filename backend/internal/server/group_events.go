package server

import (
	"database/sql"
	"errors"
	"net/http"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"
)

// 群組共用行事曆：群組成員都看得到、都可以新增；
// 修改 / 刪除限建立者或群組建立者；「工作」的完成勾選所有成員都能改。

type groupEventDTO struct {
	ID        int64     `json:"id"`
	GroupID   int64     `json:"group_id"`
	GroupName string    `json:"group_name"`
	Creator   userBrief `json:"creator"`
	Title     string    `json:"title"`
	Kind      string    `json:"kind"`
	StartAt   int64     `json:"start_at"`
	EndAt     *int64    `json:"end_at"`
	AllDay    bool      `json:"all_day"`
	RemindMin int       `json:"remind_min"`
	Location  string    `json:"location"`
	Note      string    `json:"note"`
	Done      bool      `json:"done"`
	CanEdit   bool      `json:"can_edit"`
	UpdatedAt time.Time `json:"updated_at"`
}

type groupEventReq struct {
	GroupID   int64   `json:"group_id"`
	Title     *string `json:"title"`
	Kind      *string `json:"kind"`
	StartAt   *int64  `json:"start_at"`
	EndAt     *int64  `json:"end_at"`
	AllDay    *bool   `json:"all_day"`
	RemindMin *int    `json:"remind_min"`
	Location  *string `json:"location"`
	Note      *string `json:"note"`
	Done      *bool   `json:"done"`
	ClearEnd  bool    `json:"clear_end"`
}

const groupEventCols = `e.id, e.group_id, g.name, u.id, u.account, u.nickname, e.title, e.kind, e.start_at, e.end_at,
	e.all_day, e.remind_min, e.location, e.note, e.done, (e.creator_id = ? OR g.owner_id = ?), e.updated_at`

func scanGroupEvent(sc interface{ Scan(...any) error }) (groupEventDTO, error) {
	var d groupEventDTO
	var end sql.NullInt64
	err := sc.Scan(&d.ID, &d.GroupID, &d.GroupName, &d.Creator.ID, &d.Creator.Account, &d.Creator.Nickname, &d.Title, &d.Kind,
		&d.StartAt, &end, &d.AllDay, &d.RemindMin, &d.Location, &d.Note, &d.Done, &d.CanEdit, &d.UpdatedAt)
	if end.Valid {
		v := end.Int64
		d.EndAt = &v
	}
	return d, err
}

func validEventFields(r *groupEventReq) *apiError {
	if r.Title != nil {
		t := strings.TrimSpace(*r.Title)
		r.Title = &t
		if n := utf8.RuneCountInString(t); n < 1 || n > 100 {
			e := badRequest("請輸入標題（100 字以內）")
			return &e
		}
	}
	if r.Kind != nil && *r.Kind != "EVENT" && *r.Kind != "TASK" {
		return &errBadRequest
	}
	if r.Location != nil && utf8.RuneCountInString(*r.Location) > 100 || r.Note != nil && utf8.RuneCountInString(*r.Note) > 1000 {
		e := badRequest("地點或備註太長")
		return &e
	}
	if r.RemindMin != nil && (*r.RemindMin < -1 || *r.RemindMin > 60*24*30) {
		return &errBadRequest
	}
	// 合理時間範圍：2000 ~ 2100 年
	okTime := func(v int64) bool { return v > 946684800000 && v < 4102444800000 }
	if r.StartAt != nil && !okTime(*r.StartAt) || r.EndAt != nil && !okTime(*r.EndAt) {
		return &errBadRequest
	}
	if r.StartAt != nil && r.EndAt != nil && *r.EndAt < *r.StartAt {
		e := badRequest("結束時間不能早於開始時間")
		return &e
	}
	return nil
}

// GET /api/v1/group-events?from=<ms>&to=<ms>[&group_id=]
func (s *Server) handleListGroupEvents(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	q := r.URL.Query()
	from, err1 := strconv.ParseInt(q.Get("from"), 10, 64)
	to, err2 := strconv.ParseInt(q.Get("to"), 10, 64)
	if err1 != nil || err2 != nil || to <= from || to-from > 400*24*3600*1000 {
		s.fail(w, badRequest("時間範圍錯誤"))
		return
	}
	sqlq := `SELECT ` + groupEventCols + `
	           FROM group_events e
	           JOIN user_groups g ON g.id = e.group_id
	           JOIN group_members gm ON gm.group_id = e.group_id AND gm.user_id = ?
	           JOIN users u ON u.id = e.creator_id
	          WHERE e.start_at < ? AND COALESCE(e.end_at, e.start_at) >= ?`
	args := []any{ai.UserID, ai.UserID, ai.UserID, to, from}
	if g := q.Get("group_id"); g != "" {
		gid, ok := parseID(g)
		if !ok {
			s.fail(w, errBadRequest)
			return
		}
		sqlq += ` AND e.group_id = ?`
		args = append(args, gid)
	}
	sqlq += ` ORDER BY e.all_day DESC, e.start_at LIMIT 1000`
	rows, err := s.db.QueryContext(ctx, sqlq, args...)
	if err != nil {
		s.internal(w, err)
		return
	}
	defer rows.Close()
	items := []groupEventDTO{}
	for rows.Next() {
		d, err := scanGroupEvent(rows)
		if err != nil {
			s.internal(w, err)
			return
		}
		items = append(items, d)
	}
	if err := rows.Err(); err != nil {
		s.internal(w, err)
		return
	}
	s.ok(w, map[string]any{"items": items})
}

func (s *Server) writeGroupEvent(w http.ResponseWriter, r *http.Request, id, viewer int64) {
	d, err := scanGroupEvent(s.db.QueryRowContext(r.Context(), `SELECT `+groupEventCols+`
	   FROM group_events e JOIN user_groups g ON g.id = e.group_id JOIN users u ON u.id = e.creator_id
	  WHERE e.id = ?`, viewer, viewer, id))
	if err != nil {
		s.internal(w, err)
		return
	}
	s.ok(w, d)
}

// POST /api/v1/group-events
func (s *Server) handleCreateGroupEvent(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	if e := s.rateLimit(ctx, "rl:gevent:user:"+itoa(ai.UserID), 60, time.Minute); e != nil {
		s.fail(w, *e)
		return
	}
	var req groupEventReq
	if err := decodeJSONLimit(w, r, &req, 16*1024); err != nil || req.Title == nil || req.StartAt == nil {
		s.fail(w, errBadRequest)
		return
	}
	if e := validEventFields(&req); e != nil {
		s.fail(w, *e)
		return
	}
	member, _, err := s.groupRole(ctx, req.GroupID, ai.UserID)
	if err != nil {
		s.internal(w, err)
		return
	}
	if !member {
		s.fail(w, apiError{http.StatusForbidden, CodeForbidden, "你不在這個群組", 0})
		return
	}
	kind, remind, loc, note, allDay := "EVENT", -1, "", "", false
	if req.Kind != nil {
		kind = *req.Kind
	}
	if req.RemindMin != nil {
		remind = *req.RemindMin
	}
	if req.Location != nil {
		loc = strings.TrimSpace(*req.Location)
	}
	if req.Note != nil {
		note = strings.TrimSpace(*req.Note)
	}
	if req.AllDay != nil {
		allDay = *req.AllDay
	}
	res, err := s.db.ExecContext(ctx,
		`INSERT INTO group_events (group_id, creator_id, title, kind, start_at, end_at, all_day, remind_min, location, note, updated_by)
		 VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		req.GroupID, ai.UserID, *req.Title, kind, *req.StartAt, req.EndAt, allDay, remind, loc, note, ai.UserID)
	if err != nil {
		s.internal(w, err)
		return
	}
	id, _ := res.LastInsertId()
	s.writeGroupEvent(w, r, id, ai.UserID)
}

// 取得行程並確認權限：成員才看得到；canEdit = 建立者或群組建立者
func (s *Server) groupEventAccess(w http.ResponseWriter, r *http.Request) (id int64, canEdit, ok bool) {
	ctx, ai := r.Context(), authFrom(r.Context())
	id, valid := parseID(r.PathValue("id"))
	if !valid {
		s.fail(w, errBadRequest)
		return 0, false, false
	}
	var creator, gid int64
	err := s.db.QueryRowContext(ctx, `SELECT creator_id, group_id FROM group_events WHERE id = ?`, id).Scan(&creator, &gid)
	if errors.Is(err, sql.ErrNoRows) {
		s.fail(w, apiError{http.StatusNotFound, CodeNotFound, "此行程已被刪除", 0})
		return 0, false, false
	}
	if err != nil {
		s.internal(w, err)
		return 0, false, false
	}
	member, owner, err := s.groupRole(ctx, gid, ai.UserID)
	if err != nil {
		s.internal(w, err)
		return 0, false, false
	}
	if !member {
		s.fail(w, apiError{http.StatusNotFound, CodeNotFound, "此行程已被刪除", 0})
		return 0, false, false
	}
	return id, creator == ai.UserID || owner == ai.UserID, true
}

// PATCH /api/v1/group-events/{id}
func (s *Server) handleUpdateGroupEvent(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	id, canEdit, ok := s.groupEventAccess(w, r)
	if !ok {
		return
	}
	var req groupEventReq
	if err := decodeJSONLimit(w, r, &req, 16*1024); err != nil {
		s.fail(w, errBadRequest)
		return
	}
	if e := validEventFields(&req); e != nil {
		s.fail(w, *e)
		return
	}
	onlyDone := req.Title == nil && req.Kind == nil && req.StartAt == nil && req.EndAt == nil && req.AllDay == nil &&
		req.RemindMin == nil && req.Location == nil && req.Note == nil && !req.ClearEnd
	if !canEdit && !onlyDone {
		s.fail(w, apiError{http.StatusForbidden, CodeForbidden, "只有建立者或群組建立者可以修改", 0})
		return
	}
	sets, args := []string{"updated_by = ?"}, []any{ai.UserID}
	add := func(col string, v any) { sets = append(sets, col+" = ?"); args = append(args, v) }
	if req.Title != nil {
		add("title", *req.Title)
	}
	if req.Kind != nil {
		add("kind", *req.Kind)
	}
	if req.StartAt != nil {
		add("start_at", *req.StartAt)
	}
	if req.EndAt != nil {
		add("end_at", *req.EndAt)
	} else if req.ClearEnd {
		sets = append(sets, "end_at = NULL")
	}
	if req.AllDay != nil {
		add("all_day", *req.AllDay)
	}
	if req.RemindMin != nil {
		add("remind_min", *req.RemindMin)
	}
	if req.Location != nil {
		add("location", strings.TrimSpace(*req.Location))
	}
	if req.Note != nil {
		add("note", strings.TrimSpace(*req.Note))
	}
	if req.Done != nil {
		add("done", *req.Done)
	}
	args = append(args, id)
	if _, err := s.db.ExecContext(ctx, `UPDATE group_events SET `+strings.Join(sets, ", ")+` WHERE id = ?`, args...); err != nil {
		s.internal(w, err)
		return
	}
	s.writeGroupEvent(w, r, id, ai.UserID)
}

// DELETE /api/v1/group-events/{id}
func (s *Server) handleDeleteGroupEvent(w http.ResponseWriter, r *http.Request) {
	id, canEdit, ok := s.groupEventAccess(w, r)
	if !ok {
		return
	}
	if !canEdit {
		s.fail(w, apiError{http.StatusForbidden, CodeForbidden, "只有建立者或群組建立者可以刪除", 0})
		return
	}
	if _, err := s.db.ExecContext(r.Context(), `DELETE FROM group_events WHERE id = ?`, id); err != nil {
		s.internal(w, err)
		return
	}
	s.ok(w, nil)
}
