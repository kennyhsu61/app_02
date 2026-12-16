package server

import (
	"encoding/json"
	"net/http"
	"strconv"
)

// 統一回應格式：{"code":0,"message":"ok","data":{...}}
type apiResponse struct {
	Code    int    `json:"code"`
	Message string `json:"message"`
	Data    any    `json:"data,omitempty"`
}

type apiError struct {
	Status     int
	Code       int
	Message    string
	RetryAfter int
}

const (
	CodeOK                 = 0
	CodeBadRequest         = 40000
	CodeInvalidAccount     = 40001
	CodeInvalidPassword    = 40002
	CodeInvalidEmail       = 40004
	CodeInvalidPhone       = 40005
	CodePowInvalid         = 40010
	CodeChallengeInvalid   = 40011
	CodeBiometricLimit     = 40020
	CodeBiometricNameDup   = 40021
	CodeLimitReached       = 40030
	CodeInviteInvalid      = 40040
	CodeAlreadyFriend      = 40041
	CodeNotFriend          = 40042
	CodeUnauthorized       = 40100
	CodeLoginFailed        = 40101
	CodeTokenExpired       = 40102
	CodeSessionRevoked     = 40103
	CodeRefreshInvalid     = 40104
	CodeSignatureInvalid   = 40105
	CodeOldPasswordWrong   = 40106
	CodeAccountDisabled    = 40300
	CodeAccountLocked      = 40301
	CodeCredentialLocked   = 40302
	CodeForbidden          = 40310
	CodeVIPRequired        = 40320
	CodeNotFound           = 40400
	CodeCredentialInvalid  = 40401
	CodeAccountExists      = 40900
	CodeEmailExists        = 40902
	CodePayloadTooLarge    = 41300
	CodeRateLimited        = 42900
	CodeInternal           = 50000
	CodeServiceUnavailable = 50300
)

var (
	errBadRequest        = apiError{http.StatusBadRequest, CodeBadRequest, "請求格式錯誤", 0}
	errPowInvalid        = apiError{http.StatusBadRequest, CodePowInvalid, "安全驗證失敗或已過期，請重試", 0}
	errChallengeInvalid  = apiError{http.StatusBadRequest, CodeChallengeInvalid, "驗證挑戰無效或已過期，請重試", 0}
	errUnauthorized      = apiError{http.StatusUnauthorized, CodeUnauthorized, "請先登入", 0}
	errLoginFailed       = apiError{http.StatusUnauthorized, CodeLoginFailed, "帳號或密碼錯誤", 0}
	errTokenExpired      = apiError{http.StatusUnauthorized, CodeTokenExpired, "登入已逾時", 0}
	errSessionRevoked    = apiError{http.StatusUnauthorized, CodeSessionRevoked, "登入狀態已失效，請重新登入", 0}
	errRefreshInvalid    = apiError{http.StatusUnauthorized, CodeRefreshInvalid, "登入狀態已失效，請重新登入", 0}
	errSignatureInvalid  = apiError{http.StatusUnauthorized, CodeSignatureInvalid, "指紋驗證失敗", 0}
	errAccountDisabled   = apiError{http.StatusForbidden, CodeAccountDisabled, "帳號已停用", 0}
	errForbidden         = apiError{http.StatusForbidden, CodeForbidden, "沒有權限", 0}
	errNotFound          = apiError{http.StatusNotFound, CodeNotFound, "資料不存在", 0}
	errCredentialInvalid = apiError{http.StatusNotFound, CodeCredentialInvalid, "此裝置的指紋登入已失效，請用帳號密碼登入後重新設定", 0}
	errInternal          = apiError{http.StatusInternalServerError, CodeInternal, "伺服器錯誤", 0}
	errUnavailable       = apiError{http.StatusServiceUnavailable, CodeServiceUnavailable, "服務暫時無法使用", 0}
)

func badRequest(msg string) apiError { return apiError{http.StatusBadRequest, CodeBadRequest, msg, 0} }

func limitReached(msg string) apiError {
	return apiError{http.StatusBadRequest, CodeLimitReached, msg, 0}
}

func writeJSON(w http.ResponseWriter, status int, body apiResponse) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(body)
}

func (s *Server) ok(w http.ResponseWriter, data any) {
	writeJSON(w, http.StatusOK, apiResponse{Code: CodeOK, Message: "ok", Data: data})
}

func (s *Server) fail(w http.ResponseWriter, e apiError) {
	var data any
	if e.RetryAfter > 0 {
		w.Header().Set("Retry-After", strconv.Itoa(e.RetryAfter))
		data = map[string]int{"retry_after": e.RetryAfter}
	}
	writeJSON(w, e.Status, apiResponse{Code: e.Code, Message: e.Message, Data: data})
}

func (s *Server) internal(w http.ResponseWriter, err error) {
	s.log.Error("internal error", "err", err)
	s.fail(w, errInternal)
}

func itoa(n int64) string { return strconv.FormatInt(n, 10) }
