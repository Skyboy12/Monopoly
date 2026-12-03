import api, { parseGamePayload } from './api'

const CHANNEL_NAME = 'monopoly-single-tab'
const STORAGE_SIGNAL_KEY = 'monopoly_tab_signal'

const TAB_ID =
  typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function'
    ? crypto.randomUUID()
    : `tab-${Date.now()}-${Math.random().toString(36).slice(2, 9)}`

let sharedChannel = null

function getChannel() {
  if (typeof BroadcastChannel === 'undefined') return null
  if (!sharedChannel) {
    try {
      sharedChannel = new BroadcastChannel(CHANNEL_NAME)
    } catch {
      return null
    }
  }
  return sharedChannel
}

export function getTabId() {
  return TAB_ID
}

export function readStoredUserId() {
  try {
    const raw = JSON.parse(localStorage.getItem('currentUser') || '{}')
    return String(raw.userId || raw.id || raw.username || '')
  } catch {
    return ''
  }
}

export function clearAuthStorage({ onlyIfTokenMatches = '' } = {}) {
  const currentToken = localStorage.getItem('accessToken') || ''
  if (!onlyIfTokenMatches || currentToken === onlyIfTokenMatches) {
    localStorage.removeItem('accessToken')
    localStorage.removeItem('currentUser')
    localStorage.removeItem('sessionId')
  }
  sessionStorage.removeItem('activeRoomId')
}

export function broadcastTabMessage(type, payload = {}) {
  const msg = {
    type,
    tabId: TAB_ID,
    ts: Date.now(),
    nonce: Math.random().toString(36).slice(2, 8),
    ...payload,
  }
  const ch = getChannel()
  if (ch) {
    try {
      ch.postMessage(msg)
    } catch {
      // Ignore closed channel
    }
  }
  try {
    localStorage.setItem(STORAGE_SIGNAL_KEY, JSON.stringify(msg))
  } catch {
    // Ignore storage quota errors
  }
}

export function announceSessionTakeover(userId, sessionId = '') {
  if (!userId) return
  broadcastTabMessage('TAB_TAKEOVER', { userId: String(userId), sessionId })
}

export function subscribeTabMessages(handler) {
  const ch = getChannel()
  const onBc = (event) => {
    if (event?.data && event.data.tabId !== TAB_ID) {
      handler(event.data)
    }
  }
  const onStorage = (event) => {
    if (event.key !== STORAGE_SIGNAL_KEY || !event.newValue) return
    try {
      const parsed = JSON.parse(event.newValue)
      if (parsed && parsed.tabId !== TAB_ID) {
        handler(parsed)
      }
    } catch {
      // Ignore malformed signal
    }
  }
  if (ch) {
    ch.addEventListener('message', onBc)
  }
  window.addEventListener('storage', onStorage)
  return () => {
    if (ch) {
      ch.removeEventListener('message', onBc)
    }
    window.removeEventListener('storage', onStorage)
  }
}

export async function performSessionTakeover() {
  const response = await api.post('/api/v1/auth/takeover', {})
  if (response.data?.type === 'ERROR') {
    const errPayload = parseGamePayload(response.data)
    throw new Error(errPayload.message || errPayload.error || 'Không thể tiếp quản phiên.')
  }
  const payload = parseGamePayload(response.data)
  const token = payload.accessToken || payload.access_token
  const sessionId = payload.sessionId || payload.sid || ''
  if (!token) {
    throw new Error('Máy chủ không trả về token mới.')
  }
  localStorage.setItem('accessToken', token)
  if (sessionId) {
    localStorage.setItem('sessionId', sessionId)
  }
  if (payload.user) {
    localStorage.setItem('currentUser', JSON.stringify(payload.user))
  }
  const userId = payload.user?.userId || payload.user?.id || readStoredUserId()
  announceSessionTakeover(userId, sessionId)
  return { token, sessionId, payload }
}

export async function performLogout() {
  const token = localStorage.getItem('accessToken')
  try {
    if (token) {
      await api.post('/api/v1/auth/logout', {})
    }
  } catch {
    // Best-effort server logout
  } finally {
    clearAuthStorage()
  }
}
