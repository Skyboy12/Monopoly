import { BOARD_TILE_META, PLAYER_COLORS } from '../data/gameData.js'

const INITIAL_MONEY = 1_500_000
const BASE_JACKPOT = 100_000

function parseMoneyNumber(raw) {
  if (raw == null) return 0
  const digits = String(raw).replace(/[^0-9-]/g, '')
  const val = Number(digits)
  return Number.isFinite(val) ? val : 0
}

function createInitialTiles() {
  return BOARD_TILE_META.map((meta) => ({
    ...meta,
    ownerId: null,
    frozen: false,
    mortgaged: false,
    houseCount: 0,
    hasHotel: false,
    upgradeLevel: 0,
    buildingCost: meta.type === 'RAILROAD' ? 100_000 : 50_000,
    hauntedByGhostId: null,
    hauntEffect: 'NONE',
    hauntTurnsRemaining: 0,
  }))
}

function cloneState(state) {
  return {
    ...state,
    dice: state.dice ? { ...state.dice } : null,
    centerEvent: state.centerEvent ? { ...state.centerEvent, effects: [...(state.centerEvent.effects || [])] } : null,
    players: state.players.map((p) => ({
      ...p,
      ownedTiles: [...(p.ownedTiles || [])],
    })),
    tiles: state.tiles.map((t) => ({ ...t })),
  }
}

function findTileByName(tiles, name) {
  if (!name) return null
  const clean = name.trim().toLowerCase()
  const exact = tiles.find((t) => t.name.toLowerCase() === clean)
  if (exact) return exact
  return tiles.find((t) => clean.includes(t.name.toLowerCase()) || t.name.toLowerCase().includes(clean)) || null
}

function syncOwnedTiles(players, tiles) {
  const byOwner = new Map()
  players.forEach((p) => byOwner.set(p.id, []))
  tiles.forEach((t) => {
    if (t.ownerId && byOwner.has(t.ownerId)) {
      byOwner.get(t.ownerId).push(t.index)
    }
  })
  players.forEach((p) => {
    p.ownedTiles = byOwner.get(p.id) || []
  })
}

function ensurePlayer(players, name) {
  if (!name) return null
  const clean = name.trim()
  if (!clean) return null
  let found = players.find((p) => p.name.toLowerCase() === clean.toLowerCase() || p.id.toLowerCase() === clean.toLowerCase())
  if (found) return found
  const index = players.length
  const id = `replay-p-${index + 1}`
  found = {
    id,
    name: clean,
    isBot: /^Bot\b/i.test(clean),
    status: 'ACTIVE',
    money: INITIAL_MONEY,
    position: 0,
    seatNumber: index + 1,
    color: PLAYER_COLORS[index % PLAYER_COLORS.length],
    avatar: clean.charAt(0).toUpperCase(),
    ownedTiles: [],
    turnsInJail: 0,
    grudgePoints: 0,
  }
  players.push(found)
  return found
}

function parsePlayersHeader(line, players) {
  const raw = line.replace(/^Người chơi:\s*/i, '').trim()
  if (!raw) return
  raw.split(',').forEach((chunk) => {
    let text = chunk.trim()
    if (!text) return
    const statusMatch = text.match(/\((ACTIVE|IN_JAIL|GHOST|BANKRUPT)\)\s*$/i)
    if (statusMatch) {
      text = text.slice(0, statusMatch.index).trim()
    }
    const isBot = /\[Bot\]\s*$/i.test(text)
    if (isBot) {
      text = text.replace(/\[Bot\]\s*$/i, '').trim()
    }
    const p = ensurePlayer(players, text)
    if (p && isBot) {
      p.isBot = true
    }
  })
}

export function parseMatchLogFile(rawText) {
  if (typeof rawText !== 'string' || !rawText.trim()) {
    throw new Error('Tệp log trống hoặc không hợp lệ.')
  }

  const text = rawText.replace(/^\uFEFF/, '')
  const lines = text.split(/\r?\n/)

  const meta = {
    roomName: 'Monopoly Replay',
    roomId: 'replay',
    statusText: 'Đã kết thúc',
    totalTurns: 0,
    completedRounds: 0,
    winnerSummary: '',
    updatedAtText: '',
  }

  const players = []
  const logEntries = []
  let inLogBody = false

  for (const rawLine of lines) {
    const line = rawLine.trim()
    if (!line) continue

    if (!inLogBody) {
      if (line.startsWith('---')) {
        inLogBody = true
        continue
      }
      if (line.startsWith('===')) continue
      if (line.startsWith('Phòng:')) {
        const m = line.match(/^Phòng:\s*(.+?)\s*\(([^)]+)\)\s*$/)
        if (m) {
          meta.roomName = m[1].trim()
          meta.roomId = m[2].trim()
        } else {
          meta.roomName = line.replace(/^Phòng:\s*/, '').trim()
        }
        continue
      }
      if (line.startsWith('Trạng thái:')) {
        meta.statusText = line.replace(/^Trạng thái:\s*/, '').trim()
        continue
      }
      if (line.startsWith('Lượt hiện tại:')) {
        const tm = line.match(/Lượt hiện tại:\s*(\d+)/)
        const rm = line.match(/Vòng hoàn chỉnh:\s*(\d+)/)
        if (tm) meta.totalTurns = Number(tm[1])
        if (rm) meta.completedRounds = Number(rm[1])
        continue
      }
      if (line.startsWith('Kết quả:')) {
        meta.winnerSummary = line.replace(/^Kết quả:\s*/, '').trim()
        continue
      }
      if (line.startsWith('Người chơi:')) {
        parsePlayersHeader(line, players)
        continue
      }
      if (line.startsWith('Cập nhật lúc:')) {
        meta.updatedAtText = line.replace(/^Cập nhật lúc:\s*/, '').trim()
        continue
      }
    }

    const entryMatch = line.match(/^\[([^\]]+)\]\s*(.+)$/)
    if (entryMatch) {
      inLogBody = true
      logEntries.push({
        time: entryMatch[1].trim(),
        message: entryMatch[2].trim(),
      })
    }
  }

  if (logEntries.length === 0) {
    throw new Error('Không tìm thấy dòng nhật ký hợp lệ ([HH:mm:ss] ...) trong tệp.')
  }

  // Pre-scan dice/turn lines if header lacked players
  if (players.length === 0) {
    logEntries.forEach(({ message }) => {
      const turnM = message.match(/^Chuyển lượt sang (.+?) \(Turn #\d+\)/)
      if (turnM) ensurePlayer(players, turnM[1])
      const rollM = message.match(/^(?:\[Bot\]\s*)?(.+?)(?:\s*\(Bóng ma\))?\s+gieo\s+\d+\s*\+\s*\d+/)
      if (rollM) ensurePlayer(players, rollM[1])
    })
  }

  const baseState = {
    stepIndex: 0,
    time: '--:--:--',
    message: 'Khởi tạo bàn cờ',
    roomStatus: 'PLAYING',
    phase: 'AWAITING_ROLL',
    turnId: 1,
    completedRounds: 0,
    currentPlayerId: players[0]?.id || '',
    lastRollerName: '',
    dice: null,
    jackpotPool: BASE_JACKPOT,
    rentMultiplier: 1,
    centerEvent: null,
    players: players.map((p) => ({ ...p })),
    tiles: createInitialTiles(),
  }

  const frames = [cloneState(baseState)]
  let working = cloneState(baseState)

  logEntries.forEach((entry, idx) => {
    const msg = entry.message
    working = cloneState(working)
    working.stepIndex = idx + 1
    working.time = entry.time
    working.message = msg
    working.centerEvent = null

    // 1. Chuyển lượt
    let m = msg.match(/^Chuyển lượt sang (.+?) \(Turn #(\d+)\)\.?$/)
    if (m) {
      const nextP = ensurePlayer(working.players, m[1])
      working.turnId = Number(m[2])
      if (nextP) working.currentPlayerId = nextP.id
      working.phase = 'AWAITING_ROLL'
      working.tiles.forEach((t) => {
        if (t.hauntTurnsRemaining > 0) {
          t.hauntTurnsRemaining -= 1
          if (t.hauntTurnsRemaining <= 0) {
            t.hauntEffect = 'NONE'
            t.hauntedByGhostId = null
          }
        }
      })
      frames.push(cloneState(working))
      return
    }

    // 2. Gieo xúc xắc
    m = msg.match(/^(?:\[Bot\]\s*)?(.+?)(\s*\(Bóng ma\))?\s+gieo\s+(\d+)\s*\+\s*(\d+)\s*=\s*(\d+)\s*\((.+)\)$/)
    if (m) {
      const actor = ensurePlayer(working.players, m[1])
      const isGhost = Boolean(m[2])
      const d1 = Number(m[3])
      const d2 = Number(m[4])
      const total = Number(m[5])
      const route = m[6]
      const indices = Array.from(route.matchAll(/#(\d+)/g)).map((x) => Number(x[1]))
      const fromPos = indices.length > 0 ? indices[0] : (actor?.position ?? 0)
      const finalPos = indices.length > 0 ? indices[indices.length - 1] : ((fromPos + total) % 40)

      if (actor) {
        working.currentPlayerId = actor.id
        working.lastRollerName = actor.name
        if (isGhost) actor.status = 'GHOST'
        if (!isGhost && actor.status === 'IN_JAIL' && (d1 === d2 || finalPos !== 10)) {
          actor.status = 'ACTIVE'
        }
        if (!isGhost && fromPos + total >= 40 && finalPos !== 10 && actor.status === 'ACTIVE') {
          actor.money += 200_000
        }
        actor.position = finalPos
      }
      working.dice = { dice1: d1, dice2: d2, total }
      working.phase = 'AWAITING_DECISION'
      working.centerEvent = {
        key: `roll-${idx}`,
        headline: `${actor?.name || m[1]}${isGhost ? ' (👻 Bóng ma)' : ''} gieo ${total} (${d1}+${d2})`,
        route,
        effects: [],
        tone: isGhost ? 'ghost' : 'info',
      }
      frames.push(cloneState(working))
      return
    }

    // 3. Mua bất động sản
    m = msg.match(/^(?:\[Bot\]\s*)?(.+?)\s+đã mua\s+(.+?)\s+với giá\s+\$([0-9,]+)\.?$/)
    if (m) {
      const actor = ensurePlayer(working.players, m[1])
      const tile = findTileByName(working.tiles, m[2])
      const price = parseMoneyNumber(m[3])
      if (actor) actor.money = Math.max(0, actor.money - price)
      if (tile && actor) {
        tile.ownerId = actor.id
        syncOwnedTiles(working.players, working.tiles)
      }
      working.centerEvent = {
        key: `buy-${idx}`,
        headline: `${actor?.name || m[1]} đã mua ${tile?.name || m[2]}`,
        effects: [`Giá mua: $${price.toLocaleString('en-US')}`],
        tone: 'success',
      }
      frames.push(cloneState(working))
      return
    }

    // 4. Mua đứt
    m = msg.match(/^(?:\[Bot\]\s*)?(.+?)\s+đã mua đứt\s+(.+?)\s+từ\s+(.+?)\s+với giá\s+\$([0-9,]+)!?$/)
    if (m) {
      const buyer = ensurePlayer(working.players, m[1])
      const tile = findTileByName(working.tiles, m[2])
      const prevOwner = ensurePlayer(working.players, m[3])
      const price = parseMoneyNumber(m[4])
      if (buyer) buyer.money = Math.max(0, buyer.money - price)
      if (prevOwner) prevOwner.money += price
      if (tile && buyer) {
        tile.ownerId = buyer.id
        syncOwnedTiles(working.players, working.tiles)
      }
      working.centerEvent = {
        key: `buyout-${idx}`,
        headline: `${buyer?.name || m[1]} mua đứt ${tile?.name || m[2]}`,
        effects: [`Thanh toán $${price.toLocaleString('en-US')}`],
        tone: 'warn',
      }
      frames.push(cloneState(working))
      return
    }

    // 5. Nâng cấp
    m = msg.match(/^(?:\[Bot\]\s*)?(.+?)\s+đã nâng cấp\s+(.+?)\s+lên\s+(.+?)\s*\(\$([0-9,]+)\)\.?$/)
    if (m) {
      const actor = ensurePlayer(working.players, m[1])
      const tile = findTileByName(working.tiles, m[2])
      const levelText = m[3].trim().toLowerCase()
      const cost = parseMoneyNumber(m[4])
      if (actor) actor.money = Math.max(0, actor.money - cost)
      if (tile) {
        if (actor && !tile.ownerId) {
          tile.ownerId = actor.id
          syncOwnedTiles(working.players, working.tiles)
        }
        if (levelText.includes('khách sạn')) {
          tile.hasHotel = true
          tile.houseCount = 3
        } else if (levelText.startsWith('nhà cấp')) {
          const lv = Number(levelText.replace(/[^0-9]/g, '')) || (tile.houseCount + 1)
          tile.houseCount = Math.min(3, lv)
        } else if (levelText.startsWith('ga cấp')) {
          const lv = Number(levelText.replace(/[^0-9]/g, '')) || (tile.upgradeLevel + 1)
          tile.upgradeLevel = Math.min(3, lv)
        }
      }
      working.centerEvent = {
        key: `upg-${idx}`,
        headline: `${actor?.name || m[1]} nâng cấp ${tile?.name || m[2]}`,
        effects: [`${m[3]} ($${cost.toLocaleString('en-US')})`],
        tone: 'success',
      }
      frames.push(cloneState(working))
      return
    }

    // 6. Bán tài sản
    m = msg.match(/^(?:\[Bot\]\s*)?(.+?)\s+đã bán\s+(.+?)\s+thu về\s+\$([0-9,]+)\.?$/)
    if (m) {
      const actor = ensurePlayer(working.players, m[1])
      const tile = findTileByName(working.tiles, m[2])
      const refund = parseMoneyNumber(m[3])
      if (actor) actor.money += refund
      if (tile) {
        tile.ownerId = null
        tile.houseCount = 0
        tile.hasHotel = false
        tile.upgradeLevel = 0
        syncOwnedTiles(working.players, working.tiles)
      }
      working.centerEvent = {
        key: `sell-${idx}`,
        headline: `${actor?.name || m[1]} đã bán ${tile?.name || m[2]}`,
        effects: [`Thu về +$${refund.toLocaleString('en-US')}`],
        tone: 'warn',
      }
      frames.push(cloneState(working))
      return
    }

    // 7. Trả tiền thuê
    m = msg.match(/^(.+?)\s+trả\s+\$([0-9,]+)\s+tiền thuê\s+(.+?)\s+cho\s+(.+?)\.?$/)
    if (m) {
      const payer = ensurePlayer(working.players, m[1])
      const amount = parseMoneyNumber(m[2])
      const tile = findTileByName(working.tiles, m[3])
      const owner = ensurePlayer(working.players, m[4])
      if (payer) payer.money = Math.max(0, payer.money - amount)
      if (owner) owner.money += amount
      if (tile && owner && !tile.ownerId) {
        tile.ownerId = owner.id
        syncOwnedTiles(working.players, working.tiles)
      }
      working.centerEvent = {
        key: `rent-${idx}`,
        headline: `${payer?.name || m[1]} trả $${amount.toLocaleString('en-US')} tiền thuê`,
        effects: [`${tile?.name || m[3]} → ${owner?.name || m[4]}`],
        tone: 'danger',
      }
      frames.push(cloneState(working))
      return
    }

    // 8. Nộp thuế
    m = msg.match(/^(.+?)\s+nộp\s+\$([0-9,]+)\s+tiền\s+(.+?)\s*\(Quỹ Độc Đắc:\s*\$([0-9,]+)\)\.?$/)
    if (m) {
      const actor = ensurePlayer(working.players, m[1])
      const amount = parseMoneyNumber(m[2])
      const pool = parseMoneyNumber(m[4])
      if (actor) actor.money = Math.max(0, actor.money - amount)
      if (pool > 0) working.jackpotPool = pool
      working.centerEvent = {
        key: `tax-${idx}`,
        headline: `${actor?.name || m[1]} nộp thuế $${amount.toLocaleString('en-US')}`,
        effects: [`Quỹ Độc Đắc: $${working.jackpotPool.toLocaleString('en-US')}`],
        tone: 'warn',
      }
      frames.push(cloneState(working))
      return
    }

    // 9. Trúng Quỹ Độc Đắc
    m = msg.match(/^(.+?)\s+trúng\s+(.+?),\s+nhận thưởng\s+\$([0-9,]+)!?$/)
    if (m) {
      const actor = ensurePlayer(working.players, m[1])
      const amount = parseMoneyNumber(m[3])
      if (actor) actor.money += amount
      working.jackpotPool = BASE_JACKPOT
      working.centerEvent = {
        key: `jp-${idx}`,
        headline: `${actor?.name || m[1]} trúng Quỹ Độc Đắc!`,
        effects: [`+$${amount.toLocaleString('en-US')}`],
        tone: 'success',
      }
      frames.push(cloneState(working))
      return
    }

    // 10. Bảo lãnh ra tù
    m = msg.match(/^(?:\[Bot\]\s*)?(.+?)\s+đã nộp\s+\$([0-9,]+)\s+bảo lãnh ra tù\.?$/)
    if (m) {
      const actor = ensurePlayer(working.players, m[1])
      const amount = parseMoneyNumber(m[2])
      if (actor) {
        actor.money = Math.max(0, actor.money - amount)
        actor.status = 'ACTIVE'
      }
      frames.push(cloneState(working))
      return
    }

    // 11. Rút thẻ
    m = msg.match(/^(.+?)\s+rút thẻ\s+(Cơ hội|Khí vận|Thẻ):\s*(.+)$/)
    if (m) {
      const actor = ensurePlayer(working.players, m[1])
      const desc = m[3].trim()
      const gainMatch = desc.match(/(?:nhận|được|chia cổ tức|thưởng)\s+\$([0-9,]+)/i)
      const lossMatch = desc.match(/(?:nộp|trả|phạt|mất)\s+\$([0-9,]+)/i)
      if (actor && gainMatch) actor.money += parseMoneyNumber(gainMatch[1])
      else if (actor && lossMatch) actor.money = Math.max(0, actor.money - parseMoneyNumber(lossMatch[1]))
      working.centerEvent = {
        key: `card-${idx}`,
        headline: `${actor?.name || m[1]} rút thẻ ${m[2]}`,
        effects: [desc],
        tone: 'info',
      }
      frames.push(cloneState(working))
      return
    }

    // 12. Sự kiện đặc biệt
    m = msg.match(/^Sự kiện đặc biệt:\s*(.+?)\s*—\s*(.+)$/)
    if (m) {
      const evName = m[1].trim()
      const evDesc = m[2].trim()
      if (/Ngày Phát Tiền Cứu Trợ/i.test(evName)) {
        working.players.forEach((p) => {
          if (p.status === 'ACTIVE' || p.status === 'IN_JAIL') p.money += 500_000
        })
      }
      working.centerEvent = {
        key: `evt-${idx}`,
        headline: evName,
        effects: [evDesc],
        tone: 'warn',
      }
      frames.push(cloneState(working))
      return
    }

    // 13. Bóng ma / Phá sản / Đầu hàng
    m = msg.match(/^👻\s*(.+?)\s+phá sản và hóa thành Bóng ma Báo thù/)
    if (m) {
      const actor = ensurePlayer(working.players, m[1])
      if (actor) {
        actor.status = 'GHOST'
        actor.money = 0
        actor.grudgePoints = 1
      }
      working.centerEvent = {
        key: `ghost-${idx}`,
        headline: `👻 ${actor?.name || m[1]} hóa thành Bóng ma Báo thù!`,
        tone: 'ghost',
      }
      frames.push(cloneState(working))
      return
    }

    m = msg.match(/^(.+?)\s+(?:đã phá sản|đã đầu hàng|bị xử thua)/)
    if (m) {
      const actor = ensurePlayer(working.players, m[1])
      if (actor) {
        actor.status = 'BANKRUPT'
        actor.money = 0
        working.tiles.forEach((t) => {
          if (t.ownerId === actor.id) {
            t.ownerId = null
            t.houseCount = 0
            t.hasHotel = false
            t.upgradeLevel = 0
          }
        })
        syncOwnedTiles(working.players, working.tiles)
      }
      working.centerEvent = {
        key: `bankrupt-${idx}`,
        headline: msg,
        tone: 'danger',
      }
      frames.push(cloneState(working))
      return
    }

    // 14. Ám đất
    m = msg.match(/^(?:\[Bot\]\s*)?👻\s*(.+?)\s+ám\s+(.+?)\s+của\s+.+?\(([^,]+),\s*(\d+)\s+lượt\)/)
    if (m) {
      const ghost = ensurePlayer(working.players, m[1])
      const tile = findTileByName(working.tiles, m[2])
      const isNoUpgrade = /Khóa nâng cấp/i.test(m[3])
      const turns = Number(m[4]) || 2
      if (tile) {
        tile.hauntedByGhostId = ghost?.id || 'ghost'
        tile.hauntEffect = isNoUpgrade ? 'NO_UPGRADE' : 'RENT_HALVED'
        tile.hauntTurnsRemaining = turns
      }
      working.centerEvent = {
        key: `haunt-${idx}`,
        headline: `👻 ${ghost?.name || m[1]} ám ${tile?.name || m[2]}`,
        effects: [`${m[3]} (${turns} lượt)`],
        tone: 'ghost',
      }
      frames.push(cloneState(working))
      return
    }

    // 15. Hồi sinh Bóng ma
    m = msg.match(/^✨\s*(.+?)\s+hồi sinh từ Bóng ma.+?Nhận\s+\$([0-9,]+)/)
    if (m) {
      const ghost = ensurePlayer(working.players, m[1])
      const cash = parseMoneyNumber(m[2])
      if (ghost) {
        ghost.status = 'ACTIVE'
        ghost.money += cash
      }
      working.centerEvent = {
        key: `revive-${idx}`,
        headline: `✨ ${ghost?.name || m[1]} hồi sinh!`,
        effects: [`+$${cash.toLocaleString('en-US')}`],
        tone: 'success',
      }
      frames.push(cloneState(working))
      return
    }

    // 16. Kết thúc trận
    if (msg.startsWith('Ván đấu kết thúc') || msg.startsWith('Ván đấu đã kết thúc')) {
      working.roomStatus = 'FINISHED'
      working.phase = 'FINISHED'
      working.centerEvent = {
        key: `finish-${idx}`,
        headline: msg,
        tone: 'success',
      }
      frames.push(cloneState(working))
      return
    }

    // Các dòng log khác (vật phẩm, bỏ phiếu, hệ thống...) vẫn tạo frame để đồng bộ timeline
    frames.push(cloneState(working))
  })

  return {
    meta,
    frames,
    totalSteps: frames.length - 1,
  }
}
