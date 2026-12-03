const CACHE_NAME = 'monopoly-match-logs-v1'
const INDEX_KEY = 'monopoly_match_log_index_v1'
const FALLBACK_CONTENT_PREFIX = 'monopoly_match_log_txt_v1:'
const TTL_MS = 30 * 60 * 1000 // 30 minutes
const MAX_ENTRIES = 3
const CLEANUP_INTERVAL_MS = 60 * 1000 // 60 seconds

function hasWindow() {
  return typeof window !== 'undefined'
}

function hasCacheApi() {
  return hasWindow() && 'caches' in window && window.caches != null
}

function getCacheKey(roomId) {
  return `/__monopoly_match_logs__/${encodeURIComponent(String(roomId || 'unknown'))}.txt`
}

function readIndexRaw() {
  if (!hasWindow()) return []
  try {
    const raw = window.localStorage.getItem(INDEX_KEY)
    if (!raw) return []
    const parsed = JSON.parse(raw)
    return Array.isArray(parsed) ? parsed : []
  } catch {
    return []
  }
}

function writeIndexRaw(entries) {
  if (!hasWindow()) return
  try {
    window.localStorage.setItem(INDEX_KEY, JSON.stringify(entries))
  } catch {
    // Ignore storage quota errors
  }
}

async function deleteBlobForRoom(roomId) {
  if (!hasWindow() || !roomId) return
  try {
    window.localStorage.removeItem(`${FALLBACK_CONTENT_PREFIX}${roomId}`)
  } catch {
    // Ignore
  }
  if (hasCacheApi()) {
    try {
      const cache = await window.caches.open(CACHE_NAME)
      await cache.delete(getCacheKey(roomId))
    } catch {
      // Ignore Cache API errors
    }
  }
}

export function cleanupMatchLogs(now = Date.now()) {
  const entries = readIndexRaw()
  if (entries.length === 0) return []

  const valid = []
  const evicted = []

  entries.forEach((entry) => {
    if (!entry || !entry.roomId) return
    const ts = Number(entry.updatedAt || entry.createdAt || 0)
    if (ts <= 0 || now - ts > TTL_MS) {
      evicted.push(entry.roomId)
    } else {
      valid.push({ ...entry, updatedAt: ts })
    }
  })

  valid.sort((a, b) => b.updatedAt - a.updatedAt)
  const kept = valid.slice(0, MAX_ENTRIES)
  valid.slice(MAX_ENTRIES).forEach((entry) => evicted.push(entry.roomId))

  if (evicted.length > 0 || kept.length !== entries.length) {
    writeIndexRaw(kept)
    evicted.forEach((roomId) => {
      void deleteBlobForRoom(roomId)
    })
  }

  return kept
}

function formatDateTime(ts) {
  const d = new Date(ts || Date.now())
  return d.toLocaleString('vi-VN', { hour12: false })
}

function formatFileTimestamp(ts) {
  const d = new Date(ts || Date.now())
  const pad = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}${pad(d.getMonth() + 1)}${pad(d.getDate())}-${pad(d.getHours())}${pad(d.getMinutes())}`
}

function buildChronologicalEntries(serverTimeline = [], localNotices = []) {
  const srv = Array.isArray(serverTimeline)
    ? serverTimeline
        .filter((e) => e && e.message)
        .map((e) => ({
          id: Number(e.id ?? 0),
          ts: Number(e.ts || 0),
          message: String(e.message),
          isLocal: false,
        }))
    : []
  const loc = Array.isArray(localNotices)
    ? localNotices
        .filter((e) => e && e.message)
        .map((e) => ({
          id: 0,
          ts: Number(e.ts || 0),
          message: String(e.message),
          isLocal: true,
        }))
    : []

  return [...srv, ...loc].sort((a, b) => {
    if (!a.isLocal && !b.isLocal && a.id !== b.id) return a.id - b.id
    if (a.ts !== b.ts) return a.ts - b.ts
    return a.isLocal ? 1 : -1
  })
}

export function formatMatchLogText(data = {}) {
  const roomId = data.roomId || 'unknown'
  const roomName = data.roomName || 'Monopoly Party'
  const finished = Boolean(data.finished || data.status === 'FINISHED')
  const statusLabel = finished
    ? 'Đã kết thúc'
    : data.status === 'PLAYING'
      ? 'Đang chơi'
      : 'Đang chờ'
  const modeLabel = data.endlessMode ? 'Vô tận (Endless)' : 'Tiêu chuẩn'
  const turnId = Number(data.turnId ?? 0)
  const completedRounds = Number(data.completedRounds ?? 0)
  const players = Array.isArray(data.players) ? data.players : []
  const timeline = buildChronologicalEntries(data.serverTimeline, data.localNotices)

  const lines = [
    '=== NHẬT KÝ VÁN ĐẤU MONOPOLY PARTY ===',
    `Phòng: ${roomName} (${roomId})`,
    `Trạng thái: ${statusLabel}`,
    `Chế độ: ${modeLabel}`,
    `Lượt hiện tại: ${turnId} | Vòng hoàn chỉnh: ${completedRounds}`,
  ]

  if (data.winnerName || data.winReasonLabel) {
    lines.push(
      `Kết quả: ${data.winnerName || 'Chưa xác định'}${data.winReasonLabel ? ` — ${data.winReasonLabel}` : ''}`,
    )
  }

  if (players.length > 0) {
    const playerSummary = players
      .map((p) => `${p.name || p.id}${p.isBot ? ' [Bot]' : ''} (${p.status || 'ACTIVE'})`)
      .join(', ')
    lines.push(`Người chơi: ${playerSummary}`)
  }

  lines.push(`Cập nhật lúc: ${formatDateTime(data.updatedAt || Date.now())}`)
  lines.push('----------------------------------------')

  if (timeline.length === 0) {
    lines.push('(Chưa có sự kiện nào được ghi nhận)')
  } else {
    timeline.forEach((entry) => {
      const timeLabel = entry.ts
        ? new Date(entry.ts).toLocaleTimeString('vi-VN', { hour12: false })
        : '--:--:--'
      lines.push(`[${timeLabel}] ${entry.isLocal ? '[Hệ thống] ' : ''}${entry.message}`)
    })
  }

  return `\uFEFF${lines.join('\n')}`
}

export async function saveMatchLog(data = {}) {
  if (!hasWindow() || !data.roomId) return null
  const now = Date.now()
  const existing = cleanupMatchLogs(now)
  const prevEntry = existing.find((e) => e.roomId === data.roomId)

  const txt = formatMatchLogText({ ...data, updatedAt: now })
  const metaEntry = {
    roomId: String(data.roomId),
    roomName: data.roomName || prevEntry?.roomName || 'Monopoly Party',
    status: data.finished ? 'FINISHED' : data.status || prevEntry?.status || 'PLAYING',
    finished: Boolean(data.finished || prevEntry?.finished),
    turnId: Number(data.turnId ?? prevEntry?.turnId ?? 0),
    completedRounds: Number(data.completedRounds ?? prevEntry?.completedRounds ?? 0),
    endlessMode: Boolean(data.endlessMode ?? prevEntry?.endlessMode),
    winnerName: data.winnerName || prevEntry?.winnerName || '',
    winReasonLabel: data.winReasonLabel || prevEntry?.winReasonLabel || '',
    entryCount:
      (Array.isArray(data.serverTimeline) ? data.serverTimeline.length : 0) +
      (Array.isArray(data.localNotices) ? data.localNotices.length : 0),
    createdAt: prevEntry?.createdAt || now,
    updatedAt: now,
  }

  const nextList = [metaEntry, ...existing.filter((e) => e.roomId !== metaEntry.roomId)]
  nextList.sort((a, b) => b.updatedAt - a.updatedAt)
  const kept = nextList.slice(0, MAX_ENTRIES)
  const evicted = nextList.slice(MAX_ENTRIES)
  writeIndexRaw(kept)
  evicted.forEach((entry) => {
    void deleteBlobForRoom(entry.roomId)
  })

  let storedInCache = false
  if (hasCacheApi()) {
    try {
      const cache = await window.caches.open(CACHE_NAME)
      const response = new Response(txt, {
        headers: { 'Content-Type': 'text/plain; charset=utf-8' },
      })
      await cache.put(getCacheKey(metaEntry.roomId), response)
      storedInCache = true
    } catch {
      storedInCache = false
    }
  }

  if (!storedInCache) {
    try {
      window.localStorage.setItem(`${FALLBACK_CONTENT_PREFIX}${metaEntry.roomId}`, txt)
    } catch {
      // Ignore storage quota errors
    }
  }

  return metaEntry
}

export function listCachedMatches() {
  return cleanupMatchLogs()
}

export async function getMatchLogText(roomId) {
  if (!hasWindow() || !roomId) return null
  const kept = cleanupMatchLogs()
  if (!kept.some((entry) => entry.roomId === roomId)) {
    return null
  }

  if (hasCacheApi()) {
    try {
      const cache = await window.caches.open(CACHE_NAME)
      const match = await cache.match(getCacheKey(roomId))
      if (match) {
        return await match.text()
      }
    } catch {
      // Fallback to localStorage below
    }
  }

  try {
    return window.localStorage.getItem(`${FALLBACK_CONTENT_PREFIX}${roomId}`)
  } catch {
    return null
  }
}

export async function exportMatchLog(roomId, fallbackData = null) {
  if (!hasWindow()) return false
  const targetRoomId = roomId || fallbackData?.roomId || 'unknown'
  let txt = await getMatchLogText(targetRoomId)
  if (!txt && fallbackData) {
    txt = formatMatchLogText({ roomId: targetRoomId, ...fallbackData })
  }
  if (!txt) return false

  const contentWithBom = txt.startsWith('\uFEFF') ? txt : `\uFEFF${txt}`
  const safeRoomId = String(targetRoomId).replace(/[^a-zA-Z0-9_-]/g, '_')
  const filename = `monopoly-log-${safeRoomId}-${formatFileTimestamp(Date.now())}.txt`

  const blob = new Blob([contentWithBom], { type: 'text/plain;charset=utf-8' })
  const url = window.URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  window.setTimeout(() => window.URL.revokeObjectURL(url), 1000)
  return true
}

if (hasWindow()) {
  cleanupMatchLogs()
  window.setInterval(() => {
    cleanupMatchLogs()
  }, CLEANUP_INTERVAL_MS)
}
