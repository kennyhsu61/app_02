// 簡易管理工具（之後做後台前先用這個審核 VIP、查看檢舉）
//
//	go run ./cmd/admin -config config.yaml vip-requests              列出待審核的 VIP 申請
//	go run ./cmd/admin -config config.yaml vip-approve <帳號> [天數]  核准 VIP（天數省略 = 永久）
//	go run ./cmd/admin -config config.yaml vip-reject <帳號> [原因]   退回申請
//	go run ./cmd/admin -config config.yaml vip-revoke <帳號>          取消 VIP
//	go run ./cmd/admin -config config.yaml vip-list                  列出目前的 VIP 會員
//	go run ./cmd/admin -config config.yaml reports [all]             列出待處理（或全部）檢舉 / 申訴
//	go run ./cmd/admin -config config.yaml report-done <編號> [rejected]  標記檢舉已處理
//	go run ./cmd/admin -config config.yaml users <關鍵字>             搜尋會員
//	go run ./cmd/admin -config config.yaml admin-grant <帳號> [super]  設為管理後台帳號（super 可管理其他管理員）
//	go run ./cmd/admin -config config.yaml admin-revoke <帳號>          取消管理權限
//	go run ./cmd/admin -config config.yaml admin-list                  列出管理員
package main

import (
	"context"
	"database/sql"
	"flag"
	"fmt"
	"os"
	"strconv"
	"strings"
	"time"

	"lifeadmin/internal/config"
	"lifeadmin/internal/storage"
)

func main() {
	cfgPath := flag.String("config", "config.yaml", "config file")
	flag.Parse()
	args := flag.Args()
	if len(args) == 0 {
		fmt.Println("用法：users <關鍵字> | admin-grant <帳號> [super] | admin-revoke <帳號> | admin-list | vip-requests | vip-approve <帳號> [天數] | vip-reject <帳號> [原因] | vip-revoke <帳號> | vip-list | reports [all] | report-done <編號> [rejected]")
		os.Exit(2)
	}
	cfg, err := config.Load(*cfgPath)
	check(err)
	db, err := storage.OpenMySQL(cfg.MySQL)
	check(err)
	defer db.Close()
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()

	switch args[0] {
	case "admin-grant":
		need(args, 2)
		role := "admin"
		if len(args) > 2 && args[2] == "super" {
			role = "super"
		}
		_, err := db.ExecContext(ctx, `INSERT INTO admin_users (user_id, role) VALUES (?, ?) ON DUPLICATE KEY UPDATE role = VALUES(role)`,
			userID(ctx, db, args[1]), role)
		check(err)
		fmt.Printf("OK %s 已設為管理員（%s），可用同一組帳號密碼登入管理後台 APP\n", args[1], role)
	case "admin-revoke":
		need(args, 2)
		_, err := db.ExecContext(ctx, `DELETE FROM admin_users WHERE user_id = ?`, userID(ctx, db, args[1]))
		check(err)
		fmt.Println("OK 已取消管理權限")
	case "admin-list":
		rows, err := db.QueryContext(ctx, `SELECT u.account, u.nickname, a.role, a.created_at FROM admin_users a JOIN users u ON u.id = a.user_id ORDER BY a.created_at`)
		check(err)
		printRows(rows, "帳號", "暱稱", "角色", "加入時間")
	case "users":
		need(args, 2)
		kw := "%" + args[1] + "%"
		rows, err := db.QueryContext(ctx, `SELECT id, account, nickname, email, status, created_at FROM users
			WHERE account LIKE ? OR nickname LIKE ? OR email LIKE ? ORDER BY id LIMIT 50`, kw, kw, kw)
		check(err)
		printRows(rows, "ID", "帳號", "暱稱", "E-Mail", "狀態", "註冊時間")
	case "vip-requests":
		rows, err := db.QueryContext(ctx, `SELECT r.id, u.account, u.nickname, r.note, r.created_at
			FROM vip_requests r JOIN users u ON u.id = r.user_id WHERE r.status = 'pending' ORDER BY r.created_at`)
		check(err)
		printRows(rows, "編號", "帳號", "暱稱", "說明", "申請時間")
	case "vip-approve":
		need(args, 2)
		until := time.Date(2099, 12, 31, 0, 0, 0, 0, time.UTC)
		if len(args) > 2 {
			d, err := strconv.Atoi(args[2])
			if err != nil || d <= 0 {
				fail("天數需為正整數")
			}
			until = time.Now().UTC().AddDate(0, 0, d)
		}
		uid := userID(ctx, db, args[1])
		_, err := db.ExecContext(ctx, `UPDATE users SET vip_until = ? WHERE id = ?`, until, uid)
		check(err)
		_, err = db.ExecContext(ctx, `UPDATE vip_requests SET status = 'approved', reviewed_at = NOW(3) WHERE user_id = ? AND status = 'pending'`, uid)
		check(err)
		_, err = db.ExecContext(ctx, `INSERT INTO vip_logs (user_id, action, vip_until) VALUES (?, 'grant', ?)`, uid, until)
		check(err)
		fmt.Printf("OK %s 已成為 VIP，到期：%s\n", args[1], until.Format("2006-01-02"))
	case "vip-reject":
		need(args, 2)
		uid := userID(ctx, db, args[1])
		note := strings.Join(args[2:], " ")
		res, err := db.ExecContext(ctx, `UPDATE vip_requests SET status = 'rejected', review_note = ?, reviewed_at = NOW(3) WHERE user_id = ? AND status = 'pending'`, note, uid)
		check(err)
		n, _ := res.RowsAffected()
		fmt.Printf("OK 退回 %d 筆申請\n", n)
	case "vip-revoke":
		need(args, 2)
		uid := userID(ctx, db, args[1])
		_, err := db.ExecContext(ctx, `UPDATE users SET vip_until = NULL WHERE id = ?`, uid)
		check(err)
		_, err = db.ExecContext(ctx, `INSERT INTO vip_logs (user_id, action) VALUES (?, 'revoke')`, uid)
		check(err)
		fmt.Println("OK 已取消 VIP")
	case "vip-list":
		rows, err := db.QueryContext(ctx, `SELECT account, nickname, vip_until FROM users WHERE vip_until > NOW(3) ORDER BY vip_until`)
		check(err)
		printRows(rows, "帳號", "暱稱", "到期")
	case "reports":
		q := `SELECT r.id, r.kind, u.account, r.target_type, r.target, r.reason, r.detail, r.status, r.created_at
			FROM reports r JOIN users u ON u.id = r.reporter_id`
		if len(args) < 2 || args[1] != "all" {
			q += ` WHERE r.status = 'pending'`
		}
		rows, err := db.QueryContext(ctx, q+` ORDER BY r.created_at`)
		check(err)
		printRows(rows, "編號", "類型", "提出者", "對象類型", "對象", "原因", "說明", "狀態", "時間")
	case "report-done":
		need(args, 2)
		st := "resolved"
		if len(args) > 2 && args[2] == "rejected" {
			st = "rejected"
		}
		_, err := db.ExecContext(ctx, `UPDATE reports SET status = ?, handled_at = NOW(3) WHERE id = ?`, st, args[1])
		check(err)
		fmt.Println("OK")
	default:
		fail("未知指令：" + args[0])
	}
}

func userID(ctx context.Context, db *sql.DB, acct string) int64 {
	var id int64
	err := db.QueryRowContext(ctx, `SELECT id FROM users WHERE account = ?`, strings.ToLower(strings.TrimSpace(acct))).Scan(&id)
	if err == sql.ErrNoRows {
		fail("找不到帳號：" + acct)
	}
	check(err)
	return id
}

func printRows(rows *sql.Rows, headers ...string) {
	defer rows.Close()
	fmt.Println(strings.Join(headers, " | "))
	n := 0
	for rows.Next() {
		vals := make([]sql.NullString, len(headers))
		ptrs := make([]any, len(vals))
		for i := range vals {
			ptrs[i] = &vals[i]
		}
		check(rows.Scan(ptrs...))
		out := make([]string, len(vals))
		for i, v := range vals {
			out[i] = v.String
		}
		fmt.Println(strings.Join(out, " | "))
		n++
	}
	check(rows.Err())
	fmt.Printf("（共 %d 筆）\n", n)
}

func need(args []string, n int) {
	if len(args) < n {
		fail("參數不足")
	}
}

func check(err error) {
	if err != nil {
		fail(err.Error())
	}
}

func fail(msg string) {
	fmt.Fprintln(os.Stderr, msg)
	os.Exit(1)
}
