package server

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"math"
	"net/http"
	"sort"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"
)

// 共享物品的增減：
//   - 群組成員按「使用 / 補充」→ 寫一筆 shared_item_logs（applied = 0），並立即更新伺服器上的快照，大家馬上看得到。
//   - 擁有者 APP 定期取回 applied = 0 的紀錄，套用到手機上的物品後回報（ack → applied = 1）。
//   - 擁有者自己的增減也會回報一筆（applied = 1），讓成員看到完整紀錄。
//   - 擁有者上傳新快照時，尚未套用的成員增減會重新疊加上去，數量不會被蓋掉。

type shareLogReq struct {
	Action     string  `json:"action"`
	Amount     float64 `json:"amount"`
	ExpiryDate string  `json:"expiry_date"`
	Note       string  `json:"note"`
}

type shareLogDTO struct {
	ID         int64     `json:"id"`
	ItemID     int64     `json:"item_id"`
	ItemUUID   string    `json:"item_uuid,omitempty"`
	ItemName   string    `json:"item_name,omitempty"`
	User       userBrief `json:"user"`
	Action     string    `json:"action"`
	Amount     float64   `json:"amount"`
	ExpiryDate *string   `json:"expiry_date"`
	Note       string    `json:"note"`
	Applied    bool      `json:"applied"`
	CreatedAt  time.Time `json:"created_at"`
}

type pendingLog struct {
	action string
	amount float64
	expiry string
}

// 找出共享物品並確認權限：{ref} 可以是數字 ID（成員從共享清單點進來）或手機端 UUID（擁有者）
func (s *Server) shareForLog(ctx context.Context, ref string, uid int64) (id, owner int64, e *apiError, err error) {
	if uuidRe.MatchString(ref) {
		err = s.db.QueryRowContext(ctx, `SELECT id, owner_id FROM shared_items WHERE owner_id = ? AND local_uuid = ?`,
			uid, strings.ToLower(ref)).Scan(&id, &owner)
	} else if n, ok := parseID(ref); ok {
		err = s.db.QueryRowContext(ctx, `SELECT id, owner_id FROM shared_items WHERE id = ?`, n).Scan(&id, &owner)
	} else {
		return 0, 0, &errBadRequest, nil
	}
	if errors.Is(err, sql.ErrNoRows) {
		return 0, 0, &apiError{http.StatusNotFound, CodeNotFound, "此物品已停止共享", 0}, nil
	}
	if err != nil {
		return 0, 0, nil, err
	}
	if owner == uid {
		return id, owner, nil, nil
	}
	var n int
	if err = s.db.QueryRowContext(ctx,
		`SELECT COUNT(*) FROM shared_item_groups sig JOIN group_members gm ON gm.group_id = sig.group_id
		  WHERE sig.item_id = ? AND gm.user_id = ?`, id, uid).Scan(&n); err != nil {
		return 0, 0, nil, err
	}
	if n == 0 {
		return 0, 0, &apiError{http.StatusNotFound, CodeNotFound, "此物品已停止共享", 0}, nil
	}
	return id, owner, nil, nil
}

// POST /api/v1/shares/{ref}/logs
func (s *Server) handleAddShareLog(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	if e := s.rateLimit(ctx, "rl:sharelog:user:"+itoa(ai.UserID), 60, time.Minute); e != nil {
		s.fail(w, *e)
		return
	}
	var req shareLogReq
	if err := decodeJSONLimit(w, r, &req, 4*1024); err != nil {
		s.fail(w, errBadRequest)
		return
	}
	req.Note = strings.TrimSpace(req.Note)
	if (req.Action != "use" && req.Action != "restock") || !(req.Amount > 0) || req.Amount > 100000 ||
		utf8.RuneCountInString(req.Note) > 200 {
		s.fail(w, badRequest("數量或內容格式錯誤"))
		return
	}
	var expiry any
	if req.ExpiryDate != "" {
		if _, err := time.Parse("2006-01-02", req.ExpiryDate); err != nil || req.Action != "restock" {
			s.fail(w, badRequest("有效期限格式錯誤"))
			return
		}
		expiry = req.ExpiryDate
	}
	req.Amount = math.Round(req.Amount*100) / 100

	id, owner, e, err := s.shareForLog(ctx, r.PathValue("ref"), ai.UserID)
	if err != nil {
		s.internal(w, err)
		return
	}
	if e != nil {
		s.fail(w, *e)
		return
	}
	isOwner := owner == ai.UserID

	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		s.internal(w, err)
		return
	}
	defer tx.Rollback()
	var payload []byte
	if err := tx.QueryRowContext(ctx, `SELECT payload FROM shared_items WHERE id = ? FOR UPDATE`, id).Scan(&payload); err != nil {
		s.internal(w, err)
		return
	}
	res, err := tx.ExecContext(ctx,
		`INSERT INTO shared_item_logs (item_id, user_id, action, amount, expiry_date, note, applied) VALUES (?, ?, ?, ?, ?, ?, ?)`,
		id, ai.UserID, req.Action, req.Amount, expiry, req.Note, isOwner)
	if err != nil {
		s.internal(w, err)
		return
	}
	logID, _ := res.LastInsertId()
	// 擁有者的增減已在手機上完成，稍後 APP 會上傳完整快照；成員的增減要立刻反映在快照上
	if !isOwner {
		obj := map[string]any{}
		_ = json.Unmarshal(payload, &obj)
		applyShareLog(obj, pendingLog{req.Action, req.Amount, req.ExpiryDate})
		nb, _ := json.Marshal(obj)
		payload = nb
		if _, err := tx.ExecContext(ctx, `UPDATE shared_items SET payload = ?, updated_at = NOW(3) WHERE id = ?`, string(nb), id); err != nil {
			s.internal(w, err)
			return
		}
	}
	if err := tx.Commit(); err != nil {
		s.internal(w, err)
		return
	}
	s.ok(w, map[string]any{"id": logID, "item_id": id, "payload": json.RawMessage(payload)})
}

// GET /api/v1/shares/{ref}/logs：擁有者與群組成員都看得到誰做了什麼
func (s *Server) handleListShareLogs(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	id, _, e, err := s.shareForLog(ctx, r.PathValue("ref"), ai.UserID)
	if err != nil {
		s.internal(w, err)
		return
	}
	if e != nil {
		s.fail(w, *e)
		return
	}
	items, err := s.queryShareLogs(ctx,
		`SELECT l.id, l.item_id, '', '', u.id, u.account, u.nickname, l.action, l.amount, l.expiry_date, l.note, l.applied, l.created_at
		   FROM shared_item_logs l JOIN users u ON u.id = l.user_id
		  WHERE l.item_id = ? ORDER BY l.id DESC LIMIT 200`, id)
	if err != nil {
		s.internal(w, err)
		return
	}
	s.ok(w, map[string]any{"items": items})
}

// GET /api/v1/shares/pending：擁有者尚未套用到手機的成員增減（依時間先後）
func (s *Server) handlePendingShareLogs(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	items, err := s.queryShareLogs(ctx,
		`SELECT l.id, l.item_id, si.local_uuid, si.name, u.id, u.account, u.nickname, l.action, l.amount, l.expiry_date, l.note, l.applied, l.created_at
		   FROM shared_item_logs l
		   JOIN shared_items si ON si.id = l.item_id
		   JOIN users u ON u.id = l.user_id
		  WHERE si.owner_id = ? AND l.applied = 0 ORDER BY l.id LIMIT 500`, ai.UserID)
	if err != nil {
		s.internal(w, err)
		return
	}
	s.ok(w, map[string]any{"items": items})
}

// POST /api/v1/shares/pending/ack {"ids":[...]}：擁有者 APP 已套用
func (s *Server) handleAckShareLogs(w http.ResponseWriter, r *http.Request) {
	ctx, ai := r.Context(), authFrom(r.Context())
	var req struct {
		IDs []int64 `json:"ids"`
	}
	if err := decodeJSONLimit(w, r, &req, 32*1024); err != nil || len(req.IDs) == 0 || len(req.IDs) > 500 {
		s.fail(w, errBadRequest)
		return
	}
	ph := strings.TrimSuffix(strings.Repeat("?,", len(req.IDs)), ",")
	args := []any{ai.UserID}
	for _, id := range req.IDs {
		args = append(args, id)
	}
	res, err := s.db.ExecContext(ctx,
		`UPDATE shared_item_logs l JOIN shared_items si ON si.id = l.item_id SET l.applied = 1
		  WHERE si.owner_id = ? AND l.id IN (`+ph+`)`, args...)
	if err != nil {
		s.internal(w, err)
		return
	}
	n, _ := res.RowsAffected()
	s.ok(w, map[string]any{"acked": n})
}

func (s *Server) queryShareLogs(ctx context.Context, q string, args ...any) ([]shareLogDTO, error) {
	rows, err := s.db.QueryContext(ctx, q, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []shareLogDTO{}
	for rows.Next() {
		var d shareLogDTO
		var exp sql.NullTime
		if err := rows.Scan(&d.ID, &d.ItemID, &d.ItemUUID, &d.ItemName, &d.User.ID, &d.User.Account, &d.User.Nickname,
			&d.Action, &d.Amount, &exp, &d.Note, &d.Applied, &d.CreatedAt); err != nil {
			return nil, err
		}
		if exp.Valid {
			v := exp.Time.Format("2006-01-02")
			d.ExpiryDate = &v
		}
		out = append(out, d)
	}
	return out, rows.Err()
}

// 擁有者上傳新快照時，把尚未套用的成員增減疊加上去
func (s *Server) reapplyPending(ctx context.Context, tx *sql.Tx, itemID int64, payload json.RawMessage) (json.RawMessage, error) {
	rows, err := tx.QueryContext(ctx,
		`SELECT action, amount, expiry_date FROM shared_item_logs WHERE item_id = ? AND applied = 0 ORDER BY id`, itemID)
	if err != nil {
		return nil, err
	}
	var logs []pendingLog
	for rows.Next() {
		var p pendingLog
		var exp sql.NullTime
		if err := rows.Scan(&p.action, &p.amount, &exp); err != nil {
			rows.Close()
			return nil, err
		}
		if exp.Valid {
			p.expiry = exp.Time.Format("2006-01-02")
		}
		logs = append(logs, p)
	}
	rows.Close()
	if err := rows.Err(); err != nil || len(logs) == 0 {
		return payload, err
	}
	obj := map[string]any{}
	if json.Unmarshal(payload, &obj) != nil {
		return payload, nil
	}
	for _, p := range logs {
		applyShareLog(obj, p)
	}
	b, err := json.Marshal(obj)
	return b, err
}

// ---------- 快照數量計算（與 APP 的 LocalRepository.useItem / restock 相同規則） ----------

var useTypeByLabel = map[string]string{"用完即消失": "CONSUMABLE", "可使用 N 次": "PORTION", "可重複使用": "REUSABLE"}

func num(obj map[string]any, k string) float64 {
	switch v := obj[k].(type) {
	case float64:
		return v
	case string:
		f, _ := strconv.ParseFloat(v, 64)
		return f
	}
	return 0
}

func fmtNum(f float64) string {
	if f == math.Floor(f) {
		return strconv.FormatInt(int64(f), 10)
	}
	return strconv.FormatFloat(f, 'f', 1, 64)
}

type batch struct {
	Left   float64 `json:"left"`
	Expiry string  `json:"expiry_date,omitempty"`
}

func applyShareLog(obj map[string]any, p pendingLog) {
	ut, _ := obj["use_type_code"].(string)
	if ut == "" {
		label, _ := obj["use_type"].(string)
		ut = useTypeByLabel[label]
	}
	if ut == "" {
		ut = "CONSUMABLE"
	}
	qty, rem, portions := num(obj, "quantity"), num(obj, "remaining"), num(obj, "portions")
	unit, _ := obj["unit"].(string)

	var batches []batch
	if raw, ok := obj["batches"]; ok {
		b, _ := json.Marshal(raw)
		_ = json.Unmarshal(b, &batches)
	}
	units := p.amount // 換算成「單位」（罐、盒…）
	if ut == "PORTION" && portions > 0 && p.action == "use" {
		units = p.amount / portions
	}

	switch p.action {
	case "use":
		switch ut {
		case "CONSUMABLE":
			qty = math.Max(0, qty-p.amount)
			if qty <= 0 {
				obj["status"] = "已用完"
			}
		case "PORTION":
			rem = math.Max(0, rem-p.amount)
			if portions > 0 {
				qty = math.Ceil(rem / portions)
			}
			if rem <= 0 {
				obj["status"] = "已用完"
			}
		case "REUSABLE":
			obj["use_count"] = num(obj, "use_count") + 1
		}
		if ut != "REUSABLE" {
			// 先用最早到期的批次
			sort.SliceStable(batches, func(i, j int) bool { return batchLess(batches[i], batches[j]) })
			left := units
			for i := range batches {
				if left <= 0 {
					break
				}
				d := math.Min(batches[i].Left, left)
				batches[i].Left -= d
				left -= d
			}
		}
	case "restock":
		if ut == "PORTION" {
			rem += p.amount * portions
		}
		qty += p.amount
		obj["status"] = "使用中"
		batches = append(batches, batch{Left: p.amount, Expiry: p.expiry})
	}

	kept := batches[:0]
	for _, b := range batches {
		if b.Left > 0.0001 {
			b.Left = math.Round(b.Left*1000) / 1000
			kept = append(kept, b)
		}
	}
	if len(kept) > 0 || obj["batches"] != nil {
		obj["batches"] = kept
		// 有效期限 = 還有剩的批次中最早到期的
		earliest := ""
		for _, b := range kept {
			if b.Expiry != "" && (earliest == "" || b.Expiry < earliest) {
				earliest = b.Expiry
			}
		}
		if earliest != "" {
			obj["expiry_date"] = earliest
		}
	} else if p.action == "restock" && p.expiry != "" {
		if cur, _ := obj["expiry_date"].(string); cur == "" || p.expiry < cur {
			obj["expiry_date"] = p.expiry
		}
	}

	obj["quantity"] = qty
	obj["remaining"] = rem
	switch ut {
	case "CONSUMABLE":
		obj["stock"] = "剩 " + fmtNum(qty) + " " + unit
	case "PORTION":
		st := "剩 " + fmtNum(rem) + " 次"
		if portions > 0 {
			st += "（約 " + fmtNum(math.Ceil(rem/portions)) + " " + unit + "）"
		}
		obj["stock"] = st
	case "REUSABLE":
		obj["stock"] = "已使用 " + fmtNum(num(obj, "use_count")) + " 次"
	}
}

// 有到期日的排前面（早到期先用），沒有到期日的最後
func batchLess(a, b batch) bool {
	if a.Expiry == "" {
		return false
	}
	if b.Expiry == "" {
		return true
	}
	return a.Expiry < b.Expiry
}
