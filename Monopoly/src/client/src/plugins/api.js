import axios from 'axios'

const api = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || '',
  timeout: 10000,
  headers: {
    'Content-Type': 'application/json',
    Accept: 'application/json',
  },
})

function isHtmlResponse(data) {
  return typeof data === 'string' && /<html|<!doctype/i.test(data)
}

api.interceptors.request.use((config) => {
  const token = localStorage.getItem('accessToken')
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

api.interceptors.response.use(
  (response) => response,
  (error) => {
    const status = error.response?.status
    const requestUrl = String(error.config?.url || '')
    const isAuthEntry =
      /\/auth\/login\b/i.test(requestUrl) || /\/auth\/register\b/i.test(requestUrl)
    const errData = parseGamePayload(error.response?.data)
    const errCode = String(
      errData?.error || errData?.code || error.response?.data?.error || '',
    )

    if (!isAuthEntry && !isHtmlResponse(error.response?.data) && (status === 401 || errCode === 'SESSION_REVOKED')) {
      const errMsg = String(errData?.message || '')
      const isRevoked =
        errCode === 'SESSION_REVOKED' || /SESSION_REVOKED/i.test(errMsg)

      const authHeader = String(error.config?.headers?.Authorization || '')
      const sentToken = authHeader.replace(/^Bearer\s+/i, '').trim()
      const currentToken = localStorage.getItem('accessToken') || ''

      if (!sentToken || sentToken === currentToken) {
        localStorage.removeItem('accessToken')
        localStorage.removeItem('currentUser')
        localStorage.removeItem('sessionId')
        sessionStorage.removeItem('activeRoomId')
      }

      const notice = isRevoked
        ? errMsg || 'Tài khoản đã đăng nhập ở thiết bị khác. Phiên hiện tại đã đăng xuất.'
        : 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.'
      sessionStorage.setItem('authNotice', notice)

      if (typeof window !== 'undefined') {
        window.dispatchEvent(
          new CustomEvent('monopoly:session-revoked', {
            detail: { revoked: isRevoked, message: notice },
          }),
        )
      }
    }
    return Promise.reject(error)
  },
)

/**
 * Safely parse a backend GameMessage (or plain object) into its payload object.
 */
export function parseGamePayload(data) {
  if (!data) return {}
  if (data.payload === undefined || data.payload === null) return data
  if (typeof data.payload === 'string') {
    const trimmed = data.payload.trim()
    if (!trimmed) return {}
    try {
      return JSON.parse(trimmed)
    } catch {
      return { message: data.payload }
    }
  }
  return data.payload
}

/**
 * Extract a user-facing error message from an Axios/GameMessage error response.
 */
export function getApiError(error, fallback = 'Không thể kết nối máy chủ.') {
  const responseData = error?.response?.data
  if (isHtmlResponse(responseData)) {
    return 'Kết nối qua Cloudflare tạm thời gián đoạn. Vui lòng thử lại sau.'
  }
  if (responseData) {
    const parsed = parseGamePayload(responseData)
    if (parsed && typeof parsed === 'object') {
      if (parsed.message) return parsed.message
      if (parsed.error) return parsed.error
    }
    if (responseData.message) return responseData.message
    if (responseData.error) return responseData.error
  }
  return error?.message || fallback
}

export default api
