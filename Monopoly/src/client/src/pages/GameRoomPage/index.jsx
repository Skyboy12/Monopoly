import { useCallback, useEffect, useRef, useState } from 'react'
import { useLocation, useNavigate, useSearchParams } from 'react-router-dom'
import {
  Dices,
  MapPin,
  LogOut,
  Sparkles,
  Timer,
  Users,
  ScrollText,
  Home,
  Zap,
  Landmark,
  ArrowRightCircle,
  Backpack,
  ShieldCheck,
  Wand2,
  Flame,
  Gavel,
  Shuffle,
  Play,
  Copy,
  Wifi,
  WifiOff,
  KeyRound,
  RefreshCw,
  Building2,
  Handshake,
  Ghost,
  Flag,
  SlidersHorizontal,
  Vote,
  Lock,
  Infinity as InfinityIcon,
  Check,
  X,
} from 'lucide-react'
import Board from '../../components/Board'
import SessionGuardModal from '../../components/SessionGuardModal'
import {
  BOARD_TILE_META,
  ITEM_UI_META,
  PLAYER_COLORS,
  PURCHASABLE_TYPES,
} from '../../data/gameData'
import api, { getApiError, parseGamePayload } from '../../plugins/api'
import { createGameSocket } from '../../plugins/gameSocket'
import { saveMatchLog } from '../../plugins/matchLogCache'
import { useSingleTabGuard } from '../../plugins/useSingleTabGuard'
import { BAIL_AMOUNT, formatMoney } from '../../utils/money'

const DEFAULT_ROOM_SETTINGS = {
  endlessMode: false,
  winTwoHotelMonopolies: true,
  winThreeRailroads: true,
  winThreeColorMonopolies: true,
  winTurnLimit: true,
  maxTurns: 80,
}

function readStoredUser() {
  try {
    return JSON.parse(localStorage.getItem('currentUser') || '{}')
  } catch {
    return {}
  }
}

function decoratePlayers(players = []) {
  return players.map((player, index) => ({
    ...player,
    seatNumber: index + 1,
    color: PLAYER_COLORS[index % PLAYER_COLORS.length],
    avatar: (player.name || player.id || '?').charAt(0).toUpperCase(),
  }))
}

function isItemPhaseCompatible(enginePhase, triggerPhase) {
  if (!triggerPhase) return false
  if (triggerPhase === 'PRE_ROLL') return enginePhase === 'AWAITING_ROLL'
  if (triggerPhase === 'PRE_ROLL_OR_DECISION') {
    return enginePhase === 'AWAITING_ROLL' || enginePhase === 'AWAITING_DECISION'
  }
  if (triggerPhase === 'ON_LAND') {
    return enginePhase === 'RESOLVING_ACTION' || enginePhase === 'AWAITING_DECISION'
  }
  if (triggerPhase === 'AWAITING_DECISION') return enginePhase === 'AWAITING_DECISION'
  return false
}

function ItemIcon({ itemId, size = 18 }) {
  switch (itemId) {
    case 'MAGIC_DICE':
      return <Wand2 size={size} />
    case 'RENT_SHIELD':
      return <ShieldCheck size={size} />
    case 'DYNAMITE':
      return <Flame size={size} />
    case 'ARREST_WARRANT':
      return <Gavel size={size} />
    case 'FORTUNE_SWAP':
      return <Shuffle size={size} />
    case 'HOSTILE_TAKEOVER':
    default:
      return <Zap size={size} />
  }
}

function getTargetableTiles(itemId, tiles = [], playerId = '', myMoney = 0) {
  if (itemId === 'DYNAMITE') {
    return tiles.filter(
      (t) =>
        t.type === 'STREET' &&
        Boolean(t.ownerId) &&
        t.ownerId !== playerId &&
        ((t.houseCount ?? 0) > 0 || Boolean(t.hasHotel)),
    )
  }
  if (itemId === 'HOSTILE_TAKEOVER') {
    return tiles.filter((t) => {
      if (!t.ownerId || t.ownerId === playerId) return false
      const buildingCost = t.buildingCost || 50000
      const buildingVal =
        t.type === 'RAILROAD'
          ? (t.upgradeLevel ?? 0) * (t.buildingCost || 100000)
          : t.hasHotel
            ? 5 * buildingCost
            : (t.houseCount ?? 0) * buildingCost
      const takeoverCost = (t.price || 0) + buildingVal
      return (myMoney ?? 0) >= takeoverCost
    })
  }
  return tiles.filter((t) => t.type === 'STREET' && t.ownerId && t.ownerId !== playerId)
}

function describePhase(roomStatus, phase) {
  if (roomStatus === 'WAITING') return 'Đang chờ người chơi'
  if (roomStatus === 'FINISHED') return 'Ván đấu kết thúc'
  switch (phase) {
    case 'ORDER_ROLLING':
      return 'Tung xúc xắc thứ tự lượt'
    case 'AWAITING_ROLL':
      return 'Chờ gieo xúc xắc'
    case 'AWAITING_GHOST_INTERRUPT':
      return 'Bóng ma can thiệp xúc xắc'
    case 'RESOLVING_ACTION':
      return 'Đang xử lý ô cờ'
    case 'AWAITING_DECISION':
      return 'Quyết định mua / kết thúc lượt'
    case 'AWAITING_DEBT_SETTLEMENT':
      return 'Cần bán tài sản trả nợ'
    case 'TIMEOUT':
      return 'Hết giờ — Bot tiếp quản'
    case 'FINISHED':
      return 'Đã kết thúc'
    default:
      return phase || 'Đang chơi'
  }
}

export default function GameRoomPage() {
  const navigate = useNavigate()
  const location = useLocation()
  const [searchParams] = useSearchParams()

  const resolvedRoomId =
    location.state?.roomId ||
    searchParams.get('roomId') ||
    sessionStorage.getItem('activeRoomId') ||
    ''

  const [currentUser, setCurrentUser] = useState(readStoredUser)
  const playerId = currentUser.userId || currentUser.id || ''

  const [gameState, setGameState] = useState({
    roomId: resolvedRoomId,
    roomName: 'Đang tải phòng...',
    hostId: '',
    maxPlayers: 4,
    hasPassword: false,
    completedRounds: 0,
    settings: { ...DEFAULT_ROOM_SETTINGS },
    endVote: null,
    roomStatus: 'WAITING',
    turnId: location.state?.turnId ?? 1,
    maxTurns: 80,
    phase: 'AWAITING_ROLL',
    botControl: false,
    currentPlayerId: '',
    players: [],
    tiles: BOARD_TILE_META.map((tile) => ({ ...tile, ownerId: null, frozen: false })),
    lastDice: null,
    turnTimeoutSeconds: 30,
    activeEvents: [],
    rentMultiplier: 1,
    jackpotPool: 100000,
    forcedDiceValue: null,
    upgradeTileIndex: -1,
    buyoutTileIndex: -1,
    upgradedThisTurn: false,
    winnerId: '',
    winReason: '',
    winReasonLabel: '',
    orderRoll: null,
    ghostInterrupt: null,
  })

  const [loadingSnapshot, setLoadingSnapshot] = useState(true)
  const [startingGame, setStartingGame] = useState(false)
  const [savingSettings, setSavingSettings] = useState(false)
  const [rolling, setRolling] = useState(false)
  const [hoveredPlayerId, setHoveredPlayerId] = useState(null)
  const [pinnedPlayerId, setPinnedPlayerId] = useState(null)
  const [lastRollerName, setLastRollerName] = useState('')
  const [centerEvent, setCenterEvent] = useState(null)
  const [moneyDeltas, setMoneyDeltas] = useState({})
  const centerEventTimerRef = useRef(null)
  const pendingCenterRollRef = useRef(null)
  const rollingAnimTimerRef = useRef(null)
  const prevMoneyRef = useRef({})
  const [leaving, setLeaving] = useState(false)
  const [surrenderModal, setSurrenderModal] = useState(false)
  const [surrendering, setSurrendering] = useState(false)
  const [wsConnected, setWsConnected] = useState(false)
  const [wsStatus, setWsStatus] = useState('connecting')
  const [serverTimeline, setServerTimeline] = useState([])
  const [localNotices, setLocalNotices] = useState([])
  const [itemFx, setItemFx] = useState(null)
  const [toast, setToast] = useState('')
  const [turnDeadline, setTurnDeadline] = useState(() => Date.now() + 30000)
  const [clockSkewMs, setClockSkewMs] = useState(0)
  const [nowMs, setNowMs] = useState(() => Date.now())

  // Context prompt state when using targeted items
  const [pendingItem, setPendingItem] = useState(null)
  const [desiredDiceValue, setDesiredDiceValue] = useState(7)
  const [targetPlayerId, setTargetPlayerId] = useState('')
  const [targetTileIndex, setTargetTileIndex] = useState('')

  const socketRef = useRef(null)
  const toastTimerRef = useRef(null)
  const itemFxTimerRef = useRef(null)
  const playersRef = useRef([])
  const gameStateRef = useRef(gameState)
  const lastTurnKeyRef = useRef('')
  const navigatedFinishRef = useRef(false)
  const hasConnectedOnceRef = useRef(false)
  const clockSkewRef = useRef(0)
  const localNoticeSeqRef = useRef(0)
  const fullServerTimelineRef = useRef(new Map())
  const fullLocalNoticesRef = useRef([])

  useEffect(() => {
    fullServerTimelineRef.current.clear()
    fullLocalNoticesRef.current = []
  }, [resolvedRoomId])

  const tabGuard = useSingleTabGuard({
    userId: playerId || currentUser.username || '',
    onBeforeRedirect: () => {
      socketRef.current?.disconnect()
    },
  })

  const showCenterEvent = useCallback(
    ({ key, headline, route = '', effects = [], tone = 'info', isRoll = false, turnId = null, durationMs = 3600 }) => {
      if (centerEventTimerRef.current) {
        window.clearTimeout(centerEventTimerRef.current)
      }
      const nextEvt = {
        key: key || `evt-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
        headline,
        route,
        effects: Array.isArray(effects) ? effects.filter(Boolean) : [],
        tone,
        turnId,
        ts: Date.now(),
      }
      if (isRoll) {
        pendingCenterRollRef.current = nextEvt
      } else {
        pendingCenterRollRef.current = null
      }
      setCenterEvent(nextEvt)
      centerEventTimerRef.current = window.setTimeout(() => {
        setCenterEvent(null)
        pendingCenterRollRef.current = null
      }, durationMs)
    },
    [],
  )

  const appendOrShowCenterEffect = useCallback(
    (effectText, { fallbackHeadline, tone = 'info', turnId = null, durationMs = 3800 } = {}) => {
      const pending = pendingCenterRollRef.current
      const sameTurn =
        pending &&
        Date.now() - pending.ts < 3000 &&
        (turnId == null || pending.turnId == null || Number(turnId) === Number(pending.turnId))
      if (sameTurn) {
        const mergedEffects = pending.effects.includes(effectText)
          ? pending.effects
          : [...pending.effects, effectText]
        const updated = {
          ...pending,
          tone: tone !== 'info' ? tone : pending.tone,
          effects: mergedEffects,
          key: `${pending.key}-e${mergedEffects.length}`,
        }
        pendingCenterRollRef.current = updated
        setCenterEvent(updated)
        if (centerEventTimerRef.current) {
          window.clearTimeout(centerEventTimerRef.current)
        }
        centerEventTimerRef.current = window.setTimeout(() => {
          setCenterEvent(null)
          pendingCenterRollRef.current = null
        }, durationMs)
        return
      }
      showCenterEvent({
        headline: fallbackHeadline || effectText,
        effects: fallbackHeadline && fallbackHeadline !== effectText ? [effectText] : [],
        tone,
        isRoll: false,
        turnId,
        durationMs,
      })
    },
    [showCenterEvent],
  )

  useEffect(() => {
    gameStateRef.current = gameState
    playersRef.current = gameState.players
  }, [gameState])

  const showToast = useCallback((message) => {
    if (!message) return
    setToast(message)
    if (toastTimerRef.current) {
      window.clearTimeout(toastTimerRef.current)
    }
    toastTimerRef.current = window.setTimeout(() => setToast(''), 3600)
  }, [])

  const addLocalNotice = useCallback((message) => {
    const text = String(message || '').trim()
    if (!text) return
    const ts = Date.now() - clockSkewRef.current
    localNoticeSeqRef.current += 1
    const key = `local-${ts}-${localNoticeSeqRef.current}`
    const noticeObj = { key, ts, message: text, isLocal: true }
    fullLocalNoticesRef.current.push(noticeObj)
    setLocalNotices((prev) => [noticeObj, ...prev].slice(0, 20))
  }, [])

  const mergeServerTimeline = useCallback((entries) => {
    if (!Array.isArray(entries) || entries.length === 0) return
    entries.forEach((item) => {
      if (item && item.id != null && item.message) {
        const id = Number(item.id)
        fullServerTimelineRef.current.set(id, {
          id,
          ts: Number(item.ts || Date.now()),
          message: String(item.message),
        })
      }
    })
    setServerTimeline((prev) => {
      const byId = new Map()
      prev.forEach((item) => {
        if (item && item.id != null) byId.set(Number(item.id), item)
      })
      entries.forEach((item) => {
        if (item && item.id != null && item.message) {
          const id = Number(item.id)
          byId.set(id, {
            id,
            ts: Number(item.ts || Date.now()),
            message: String(item.message),
          })
        }
      })
      return Array.from(byId.values())
        .sort((a, b) => b.id - a.id)
        .slice(0, 60)
    })
  }, [])

  const syncTurnDeadline = useCallback((payload, fallbackToDefault = false) => {
    if (typeof payload?.turnDeadlineEpochMs === 'number' && payload.turnDeadlineEpochMs > 0) {
      const skew = payload.serverTimeEpochMs ? Date.now() - payload.serverTimeEpochMs : 0
      setTurnDeadline(payload.turnDeadlineEpochMs + skew)
      setNowMs(Date.now())
      return true
    }
    if (fallbackToDefault) {
      const timeoutSec =
        Number(payload?.turnTimeoutSeconds ?? gameStateRef.current.turnTimeoutSeconds ?? 30) || 30
      setTurnDeadline(Date.now() + timeoutSec * 1000)
      setNowMs(Date.now())
    }
    return false
  }, [])

  useEffect(() => {
    return () => {
      if (toastTimerRef.current) {
        window.clearTimeout(toastTimerRef.current)
      }
      if (itemFxTimerRef.current) {
        window.clearTimeout(itemFxTimerRef.current)
      }
      if (centerEventTimerRef.current) {
        window.clearTimeout(centerEventTimerRef.current)
      }
      if (rollingAnimTimerRef.current) {
        window.clearTimeout(rollingAnimTimerRef.current)
      }
    }
  }, [])

  useEffect(() => {
    const interval = window.setInterval(() => {
      setNowMs(Date.now())
    }, 250)
    return () => window.clearInterval(interval)
  }, [])

  const resolveActorName = useCallback((id) => {
    if (!id) return 'Hệ thống'
    const found = playersRef.current.find((player) => player.id === id)
    return found ? found.name : id
  }, [])

  const goToFinish = useCallback(
    (snapshot) => {
      if (navigatedFinishRef.current) return
      navigatedFinishRef.current = true
      sessionStorage.removeItem('activeRoomId')
      const targetRoomId = snapshot.roomId || resolvedRoomId
      const winnerObj = (snapshot.players || []).find((p) => p.id === snapshot.winnerId)
      void saveMatchLog({
        roomId: targetRoomId,
        roomName: snapshot.roomName,
        status: 'FINISHED',
        finished: true,
        turnId: snapshot.turnId,
        completedRounds: snapshot.completedRounds ?? 0,
        endlessMode: Boolean(snapshot.settings?.endlessMode),
        winnerName: winnerObj?.name || snapshot.winnerId || '',
        winReasonLabel: snapshot.winReasonLabel || '',
        players: snapshot.players,
        serverTimeline: Array.from(fullServerTimelineRef.current.values()),
        localNotices: fullLocalNoticesRef.current,
      })
      const finishData = {
        roomId: targetRoomId,
        roomName: snapshot.roomName,
        players: snapshot.players,
        tiles: snapshot.tiles,
        turnId: snapshot.turnId,
        completedRounds: snapshot.completedRounds ?? 0,
        settings: snapshot.settings,
        winnerId: snapshot.winnerId || '',
        winReason: snapshot.winReason || '',
        winReasonLabel: snapshot.winReasonLabel || '',
      }
      try {
        sessionStorage.setItem('lastFinishedMatch', JSON.stringify(finishData))
      } catch {
        // Ignore storage quota errors
      }
      navigate(`/finish?roomId=${encodeURIComponent(targetRoomId)}`, {
        replace: true,
        state: finishData,
      })
    },
    [navigate, resolvedRoomId],
  )

  const applySnapshot = useCallback(
    (payload) => {
      if (!payload || typeof payload !== 'object') return

      const prev = gameStateRef.current
      const nextPlayers = Array.isArray(payload.players)
        ? decoratePlayers(payload.players)
        : prev.players
      const nextTiles =
        Array.isArray(payload.tiles) && payload.tiles.length > 0
          ? payload.tiles
          : prev.tiles
      const nextRoomStatus = payload.roomStatus || prev.roomStatus
      const nextPhase =
        payload.actionPhase ||
        (payload.phase === 'TIMEOUT'
          ? prev.phase === 'TIMEOUT'
            ? 'AWAITING_ROLL'
            : prev.phase
          : payload.phase || prev.phase)
      const nextBotControl = Boolean(payload.botControl || payload.phase === 'TIMEOUT')
      const nextTurnId = payload.turnId ?? prev.turnId
      const nextCurrentPlayerId = payload.currentPlayerId ?? prev.currentPlayerId
      const nextLastDice =
        payload.lastDice !== undefined ? payload.lastDice : prev.lastDice
      const nextTurnTimeoutSeconds = Number(
        payload.turnTimeoutSeconds ?? prev.turnTimeoutSeconds ?? 30,
      )
      const nextActiveEvents = Array.isArray(payload.activeEvents)
        ? payload.activeEvents
        : prev.activeEvents || []
      const nextRentMultiplier = Number(
        payload.rentMultiplier ?? prev.rentMultiplier ?? 1,
      )

      const nextSettings =
        payload.settings && typeof payload.settings === 'object'
          ? { ...DEFAULT_ROOM_SETTINGS, ...(prev.settings || {}), ...payload.settings }
          : prev.settings || { ...DEFAULT_ROOM_SETTINGS }
      const nextEndVote =
        payload.endVote !== undefined ? payload.endVote : prev.endVote

      const nextState = {
        roomId: payload.roomId || prev.roomId,
        roomName: payload.roomName || prev.roomName,
        hostId: payload.hostId ?? prev.hostId,
        maxPlayers: payload.maxPlayers ?? prev.maxPlayers,
        hasPassword:
          payload.hasPassword !== undefined ? Boolean(payload.hasPassword) : prev.hasPassword,
        completedRounds:
          payload.completedRounds !== undefined
            ? Number(payload.completedRounds)
            : prev.completedRounds ?? 0,
        settings: nextSettings,
        endVote: nextEndVote,
        roomStatus: nextRoomStatus,
        turnId: nextTurnId,
        maxTurns: Number(
          payload.maxTurns ?? nextSettings.maxTurns ?? prev.maxTurns ?? 80,
        ),
        phase: nextPhase,
        botControl: nextBotControl,
        currentPlayerId: nextCurrentPlayerId,
        players: nextPlayers,
        tiles: nextTiles,
        lastDice: nextLastDice,
        turnTimeoutSeconds: nextTurnTimeoutSeconds,
        activeEvents: nextActiveEvents,
        rentMultiplier: nextRentMultiplier,
        jackpotPool: Number(payload.jackpotPool ?? prev.jackpotPool ?? 100000),
        forcedDiceValue:
          payload.forcedDiceValue !== undefined ? payload.forcedDiceValue : prev.forcedDiceValue,
        upgradeTileIndex:
          payload.upgradeTileIndex !== undefined
            ? Number(payload.upgradeTileIndex)
            : prev.upgradeTileIndex,
        buyoutTileIndex:
          payload.buyoutTileIndex !== undefined
            ? Number(payload.buyoutTileIndex)
            : prev.buyoutTileIndex,
        upgradedThisTurn:
          payload.upgradedThisTurn !== undefined
            ? Boolean(payload.upgradedThisTurn)
            : prev.upgradedThisTurn,
        winnerId: payload.winnerId !== undefined ? String(payload.winnerId) : prev.winnerId,
        winReason: payload.winReason !== undefined ? String(payload.winReason) : prev.winReason,
        winReasonLabel:
          payload.winReasonLabel !== undefined
            ? String(payload.winReasonLabel)
            : prev.winReasonLabel,
        orderRoll:
          payload.orderRoll !== undefined
            ? payload.orderRoll
            : nextPhase === 'ORDER_ROLLING'
              ? prev.orderRoll
              : null,
        ghostInterrupt:
          payload.ghostInterrupt !== undefined
            ? payload.ghostInterrupt
            : nextPhase === 'AWAITING_GHOST_INTERRUPT'
              ? prev.ghostInterrupt
              : null,
      }

      const turnKey = `${nextTurnId}:${nextCurrentPlayerId}:${nextRoomStatus}`
      const turnChanged =
        lastTurnKeyRef.current !== '' && lastTurnKeyRef.current !== turnKey
      lastTurnKeyRef.current = turnKey

      gameStateRef.current = nextState
      playersRef.current = nextPlayers

      if (typeof payload.serverTimeEpochMs === 'number' && payload.serverTimeEpochMs > 0) {
        const nextSkew = Date.now() - payload.serverTimeEpochMs
        clockSkewRef.current = nextSkew
        setClockSkewMs(nextSkew)
      }

      setGameState(nextState)
      const syncedFromServer = syncTurnDeadline(payload, false)
      if (!syncedFromServer && (turnChanged || (nextRoomStatus === 'PLAYING' && prev.roomStatus !== 'PLAYING'))) {
        setTurnDeadline(Date.now() + (nextTurnTimeoutSeconds || 30) * 1000)
        setNowMs(Date.now())
      }
      if (Array.isArray(payload.timeline)) {
        mergeServerTimeline(payload.timeline)
      }
      setRolling(false)
      setLoadingSnapshot(false)

      if (nextRoomStatus === 'FINISHED') {
        goToFinish(nextState)
      }
    },
    [goToFinish, mergeServerTimeline, syncTurnDeadline],
  )

  const fetchSnapshot = useCallback(async () => {
    if (!resolvedRoomId) return
    try {
      const response = await api.get(`/api/v1/rooms/${encodeURIComponent(resolvedRoomId)}`)
      const payload = parseGamePayload(response.data)
      applySnapshot(payload)
    } catch (error) {
      if (error.response?.status === 401) {
        navigate('/login', { replace: true })
        return
      }
      const errData = parseGamePayload(error.response?.data)
      const errCode = errData?.error || errData?.code || ''
      if (
        errCode === 'ROOM_NOT_FOUND' ||
        (error.response?.status === 404 && error.response?.data?.type === 'ERROR')
      ) {
        sessionStorage.removeItem('activeRoomId')
        showToast('Phòng chơi không tồn tại hoặc đã kết thúc.')
        navigate('/', { replace: true })
        return
      }
      showToast(getApiError(error, 'Không thể tải trạng thái phòng chơi.'))
      setLoadingSnapshot(false)
    }
  }, [resolvedRoomId, applySnapshot, navigate, showToast])

  // Auth + room guard + initial REST snapshot fetch
  useEffect(() => {
    const token = localStorage.getItem('accessToken')
    if (!token) {
      navigate('/login', { replace: true })
      return undefined
    }
    if (!resolvedRoomId) {
      navigate('/', { replace: true })
      return undefined
    }
    sessionStorage.setItem('activeRoomId', resolvedRoomId)

    let cancelled = false

    if (!playerId) {
      api
        .get('/api/v1/auth/me')
        .then((res) => {
          if (cancelled) return
          const profile = parseGamePayload(res.data)
          if (profile && (profile.userId || profile.username)) {
            setCurrentUser(profile)
            localStorage.setItem('currentUser', JSON.stringify(profile))
          }
        })
        .catch(() => {
          if (!cancelled) navigate('/login', { replace: true })
        })
    }

    Promise.resolve().then(() => {
      if (!cancelled) void fetchSnapshot()
    })

    return () => {
      cancelled = true
    }
  }, [resolvedRoomId, playerId, navigate, fetchSnapshot])

  // STOMP WebSocket subscription
  useEffect(() => {
    if (!resolvedRoomId || !playerId) return undefined

    const socket = createGameSocket({
      roomId: resolvedRoomId,
      userId: playerId,
      onConnect: () => {
        setWsConnected(true)
        setWsStatus('online')
        if (hasConnectedOnceRef.current) {
          addLocalNotice('Đã khôi phục kết nối WebSocket.')
          showToast('Đã khôi phục kết nối WebSocket!')
          void fetchSnapshot()
        } else {
          hasConnectedOnceRef.current = true
          addLocalNotice('Đã kết nối máy chủ WebSocket.')
        }
      },
      onDisconnect: () => {
        setWsConnected(false)
        setRolling(false)
      },
      onStatusChange: (status) => {
        setWsStatus(status)
      },
      onAuthExpired: () => {
        navigate('/login', { replace: true })
      },
      onError: (errMsg) => {
        setRolling(false)
        showToast(errMsg)
        addLocalNotice(`Lỗi kết nối: ${errMsg}`)
      },
      onMessage: (message) => {
        const payload = parseGamePayload(message)
        switch (message.type) {
          case 'GAME_STATE_SNAPSHOT': {
            applySnapshot(payload)
            break
          }
          case 'TIMELINE_APPENDED': {
            if (payload && payload.id != null && payload.message) {
              mergeServerTimeline([payload])
            }
            break
          }
          case 'GAME_STARTED': {
            const startedPhase = payload.actionPhase || payload.phase || 'AWAITING_ROLL'
            setGameState((prev) => ({
              ...prev,
              roomStatus: 'PLAYING',
              turnId: payload.turnId ?? message.turnId ?? prev.turnId,
              phase: startedPhase,
              botControl: false,
            }))
            syncTurnDeadline(payload, true)
            break
          }
          case 'ORDER_ROLL_STARTED':
          case 'ORDER_ROLL_TIEBREAKER': {
            setRolling(false)
            setGameState((prev) => ({
              ...prev,
              roomStatus: 'PLAYING',
              phase: 'ORDER_ROLLING',
              orderRoll: payload.orderRoll || {
                ...(prev.orderRoll || {}),
                ...payload,
                entries: Array.isArray(payload.entries)
                  ? payload.entries
                  : Number(payload.round ?? 1) === Number(prev.orderRoll?.round ?? 0)
                    ? prev.orderRoll?.entries || []
                    : [],
              },
            }))
            syncTurnDeadline(
              payload.turnDeadlineEpochMs
                ? payload
                : { ...payload, turnTimeoutSeconds: Number(payload.timeoutSeconds ?? 30) },
              true,
            )
            if (message.type === 'ORDER_ROLL_TIEBREAKER') {
              showCenterEvent({
                headline: `Hòa điểm — Vòng phân định #${payload.round ?? 2}!`,
                effects: ['Những người chơi hòa điểm hãy tung lại xúc xắc thứ tự'],
                tone: 'warn',
              })
            }
            break
          }
          case 'ORDER_ROLL_SUBMITTED': {
            if (payload.orderRoll) {
              setGameState((prev) => ({ ...prev, orderRoll: payload.orderRoll }))
            } else {
              void fetchSnapshot()
            }
            break
          }
          case 'ORDER_ROLL_COMPLETED': {
            setGameState((prev) => ({
              ...prev,
              phase: payload.actionPhase || 'AWAITING_ROLL',
              turnId: payload.turnId ?? 1,
              orderRoll: null,
            }))
            syncTurnDeadline(payload, true)
            showCenterEvent({
              headline: 'Đã chốt thứ tự lượt chơi!',
              effects: payload.firstPlayerName
                ? [`${payload.firstPlayerName} đi đầu tiên`]
                : ['Trận đấu chính thức bắt đầu'],
              tone: 'success',
            })
            void fetchSnapshot()
            break
          }
          case 'GHOST_INTERRUPT_OPENED': {
            setRolling(false)
            setGameState((prev) => ({
              ...prev,
              phase: 'AWAITING_GHOST_INTERRUPT',
              ghostInterrupt: payload.ghostInterrupt || payload,
              lastDice:
                payload.dice1 != null
                  ? { dice1: payload.dice1, dice2: payload.dice2, total: payload.total }
                  : prev.lastDice,
            }))
            syncTurnDeadline(
              payload.turnDeadlineEpochMs
                ? payload
                : { ...payload, turnTimeoutSeconds: Number(payload.timeoutSeconds ?? 6) },
              true,
            )
            break
          }
          case 'GHOST_DICE_MANIPULATED': {
            const ghostName = payload.ghostName || resolveActorName(payload.ghostId)
            const delta = Number(payload.delta ?? 0)
            const newTotal = payload.newTotal ?? payload.total
            showCenterEvent({
              headline: `👻 ${ghostName} bẻ xúc xắc (${delta > 0 ? `+${delta}` : delta})!`,
              effects: [
                `Kết quả mới: ${payload.dice1 ?? ''}+${payload.dice2 ?? ''} = ${newTotal}`,
              ],
              tone: 'ghost',
              turnId: message.turnId ?? gameStateRef.current.turnId,
            })
            setGameState((prev) => ({
              ...prev,
              ghostInterrupt: null,
              lastDice:
                newTotal != null
                  ? { dice1: payload.dice1, dice2: payload.dice2, total: newTotal }
                  : prev.lastDice,
            }))
            break
          }
          case 'GHOST_CURSE_SELECTED': {
            const targetId = payload.ghostId || payload.playerId || message.senderId
            const effect = payload.effect || payload.curseEffect || 'RENT_HALVED'
            setGameState((prev) => ({
              ...prev,
              players: prev.players.map((p) =>
                p.id === targetId ? { ...p, ghostCursePreference: effect } : p,
              ),
            }))
            if (targetId === playerId) {
              showToast(
                effect === 'NO_UPGRADE'
                  ? 'Đã chọn lời nguyền: Ám khóa nâng cấp nhà (2 lượt)'
                  : 'Đã chọn lời nguyền: Ám giảm 50% tiền thuê (2 lượt)',
              )
            }
            break
          }
          case 'GHOST_GRUDGE_GAINED': {
            const targetId = payload.ghostId || payload.playerId || message.senderId
            if (payload.grudgePoints !== undefined) {
              setGameState((prev) => ({
                ...prev,
                players: prev.players.map((p) =>
                  p.id === targetId ? { ...p, grudgePoints: Number(payload.grudgePoints) } : p,
                ),
              }))
            }
            break
          }
          case 'TILE_HAUNTED': {
            const tileIdx = Number(payload.tileIndex)
            const tileName =
              payload.tileName ||
              (Number.isFinite(tileIdx) && tileIdx >= 0 ? BOARD_TILE_META[tileIdx]?.name : '') ||
              `Ô #${tileIdx}`
            const effect = payload.effect || payload.hauntEffect || 'RENT_HALVED'
            const turns = Number(payload.turns ?? payload.hauntTurnsRemaining ?? 2)
            const effectDesc =
              effect === 'NO_UPGRADE'
                ? `👻 Ám ${tileName}: Khóa nâng cấp (${turns} lượt)`
                : `👻 Ám ${tileName}: -50% tiền thuê (${turns} lượt)`
            appendOrShowCenterEffect(effectDesc, {
              fallbackHeadline: `👻 Bóng ma đã ám ${tileName}!`,
              tone: 'ghost',
              turnId: message.turnId ?? payload.turnId,
            })
            if (Number.isFinite(tileIdx) && tileIdx >= 0) {
              setGameState((prev) => ({
                ...prev,
                tiles: prev.tiles.map((t) =>
                  t.index === tileIdx
                    ? {
                        ...t,
                        hauntedByGhostId: payload.ghostId || 'ghost',
                        hauntEffect: effect,
                        hauntTurnsRemaining: turns,
                      }
                    : t,
                ),
              }))
            }
            break
          }
          case 'GHOST_REVIVED': {
            const revivedId = payload.ghostId || payload.playerId || message.senderId
            const revivedName = payload.ghostName || resolveActorName(revivedId)
            const cash = Number(payload.cashAwarded ?? payload.cash ?? payload.cashGranted ?? 400000)
            appendOrShowCenterEffect(
              `✨ ${revivedName} hồi sinh thành người chơi với ${formatMoney(cash)}!`,
              {
                fallbackHeadline: `✨ ${revivedName} đã hồi sinh!`,
                tone: 'success',
                turnId: message.turnId ?? payload.turnId,
                durationMs: 4200,
              },
            )
            void fetchSnapshot()
            break
          }
          case 'PLAYER_SURRENDERED': {
            const actorName = payload.playerName || resolveActorName(payload.playerId || message.senderId)
            const isAfk = payload.reason === 'AFK_LIMIT'
            showCenterEvent({
              headline: isAfk ? `${actorName} bị xử thua (AFK 10 lượt)` : `${actorName} đã đầu hàng!`,
              effects: [isAfk ? 'Tự động rời cuộc chơi do không thao tác' : 'Tài sản được chuyển giao'],
              tone: 'danger',
            })
            void fetchSnapshot()
            break
          }
          case 'TURN_TIMED_OUT': {
            setRolling(false)
            const eventTurnId = Number(
              payload.newTurnId ?? payload.currentTurnId ?? payload.turnId ?? message.turnId ?? 0,
            )
            const actor = payload.playerName || resolveActorName(payload.playerId || message.senderId)
            setGameState((prev) => {
              if (eventTurnId > 0 && eventTurnId < prev.turnId) return prev
              return {
                ...prev,
                botControl: true,
                phase:
                  payload.actionPhase ||
                  (prev.phase === 'TIMEOUT' ? 'AWAITING_ROLL' : prev.phase),
              }
            })
            showToast(`${actor} hết giờ — Bot đang tiếp quản lượt!`)
            break
          }
          case 'BOT_TAKEOVER': {
            setRolling(false)
            const eventTurnId = Number(
              payload.newTurnId ?? payload.currentTurnId ?? payload.turnId ?? message.turnId ?? 0,
            )
            setGameState((prev) => {
              if (eventTurnId > 0 && eventTurnId < prev.turnId) return prev
              return {
                ...prev,
                botControl: true,
                phase:
                  payload.actionPhase ||
                  (prev.phase === 'TIMEOUT' ? 'AWAITING_ROLL' : prev.phase),
              }
            })
            break
          }
          case 'DICE_ROLLED': {
            if (rollingAnimTimerRef.current) window.clearTimeout(rollingAnimTimerRef.current)
            setRolling(true)
            rollingAnimTimerRef.current = window.setTimeout(() => setRolling(false), 600)
            const eventTurnId = Number(
              payload.newTurnId ?? payload.currentTurnId ?? payload.turnId ?? message.turnId ?? 0,
            )
            const diceObj = {
              dice1: payload.dice1,
              dice2: payload.dice2,
              total: payload.total,
            }
            const rollerId = payload.playerId || message.senderId || gameStateRef.current.currentPlayerId
            const rollerName = payload.playerName || resolveActorName(rollerId)
            const isGhostRoll = payload.isGhost === true || payload.isGhost === 'true'
            if (rollerName) setLastRollerName(rollerName)

            const fromPos = payload.fromPosition !== undefined ? Number(payload.fromPosition) : null
            const toPos = Number(
              payload.finalPosition ?? payload.newPosition ?? -1,
            )
            const fromTileLabel =
              fromPos != null && fromPos >= 0
                ? `#${fromPos} ${payload.fromTileName || BOARD_TILE_META[fromPos]?.name || ''}`.trim()
                : ''
            const toTileLabel =
              toPos >= 0
                ? `#${toPos} ${payload.finalTileName || payload.toTileName || BOARD_TILE_META[toPos]?.name || ''}`.trim()
                : ''
            const routeText =
              fromTileLabel && toTileLabel && fromPos !== toPos
                ? `${fromTileLabel} → ${toTileLabel}`
                : toTileLabel || ''

            showCenterEvent({
              key: `roll-${Date.now()}`,
              headline: `${rollerName || 'Người chơi'}${isGhostRoll ? ' (👻 Bóng ma)' : ''} gieo ${payload.total} (${payload.dice1}+${payload.dice2})`,
              route: routeText,
              effects: [],
              tone: isGhostRoll ? 'ghost' : 'info',
              isRoll: true,
              turnId: payload.currentTurnId ?? message.turnId ?? gameStateRef.current.turnId,
              durationMs: 3600,
            })

            setGameState((prev) => {
              if (eventTurnId > 0 && eventTurnId < prev.turnId) return prev
              const nextPhase =
                payload.actionPhase ||
                (payload.phase === 'TIMEOUT' ? prev.phase : payload.phase || prev.phase)
              return {
                ...prev,
                turnId: payload.currentTurnId ?? message.turnId ?? prev.turnId,
                phase: nextPhase,
                ghostInterrupt: null,
                lastDice: diceObj,
                upgradeTileIndex:
                  payload.upgradeTileIndex !== undefined
                    ? Number(payload.upgradeTileIndex)
                    : prev.upgradeTileIndex,
                buyoutTileIndex:
                  payload.buyoutTileIndex !== undefined
                    ? Number(payload.buyoutTileIndex)
                    : prev.buyoutTileIndex,
                jackpotPool:
                  payload.jackpotPool !== undefined
                    ? Number(payload.jackpotPool)
                    : prev.jackpotPool,
              }
            })
            if (payload.roomStatus === 'FINISHED') {
              void fetchSnapshot()
            }
            break
          }
          case 'PROPERTY_BOUGHT': {
            const buyerId = payload.ownerId || payload.playerId || message.senderId
            const buyerName = payload.playerName || resolveActorName(buyerId)
            const tileIdx = Number(payload.tileIndex)
            const tileName =
              payload.tileName ||
              (Number.isFinite(tileIdx) && tileIdx >= 0 ? BOARD_TILE_META[tileIdx]?.name : '') ||
              `Ô #${tileIdx}`
            const nextMoney = payload.remainingMoney ?? payload.playerMoney
            showCenterEvent({
              key: `buy-${Date.now()}`,
              headline: `${buyerName || 'Người chơi'} đã mua ${tileName}`,
              effects: payload.price ? [`Giá mua: ${formatMoney(payload.price)}`] : [],
              tone: 'success',
            })
            setGameState((prev) => ({
              ...prev,
              upgradeTileIndex:
                payload.upgradeTileIndex !== undefined
                  ? Number(payload.upgradeTileIndex)
                  : prev.upgradeTileIndex,
              buyoutTileIndex:
                payload.buyoutTileIndex !== undefined
                  ? Number(payload.buyoutTileIndex)
                  : -1,
              upgradedThisTurn:
                payload.upgradedThisTurn !== undefined
                  ? Boolean(payload.upgradedThisTurn)
                  : prev.upgradedThisTurn,
              tiles:
                Number.isFinite(tileIdx) && tileIdx >= 0
                  ? prev.tiles.map((t) =>
                      t.index === tileIdx ? { ...t, ownerId: buyerId } : t,
                    )
                  : prev.tiles,
              players: prev.players.map((p) =>
                p.id === buyerId && nextMoney !== undefined
                  ? { ...p, money: Number(nextMoney) }
                  : p,
              ),
            }))
            if (payload.roomStatus === 'FINISHED') {
              void fetchSnapshot()
            }
            break
          }
          case 'PROPERTY_BOUGHT_OUT': {
            const buyerId = payload.ownerId || payload.playerId || message.senderId
            const prevOwnerId = payload.previousOwnerId || ''
            const buyerName = payload.playerName || resolveActorName(buyerId)
            const tileIdx = Number(payload.tileIndex)
            const tileName =
              payload.tileName ||
              (Number.isFinite(tileIdx) && tileIdx >= 0 ? BOARD_TILE_META[tileIdx]?.name : '') ||
              `Ô #${tileIdx}`
            showCenterEvent({
              key: `buyout-${Date.now()}`,
              headline: `${buyerName || 'Người chơi'} mua đứt ${tileName}`,
              effects: [`Thanh toán ${formatMoney(payload.price || 0)}`],
              tone: 'warn',
            })
            setGameState((prev) => ({
              ...prev,
              upgradeTileIndex:
                payload.upgradeTileIndex !== undefined
                  ? Number(payload.upgradeTileIndex)
                  : prev.upgradeTileIndex,
              buyoutTileIndex: -1,
              tiles:
                Number.isFinite(tileIdx) && tileIdx >= 0
                  ? prev.tiles.map((t) =>
                      t.index === tileIdx ? { ...t, ownerId: buyerId } : t,
                    )
                  : prev.tiles,
              players: prev.players.map((p) => {
                if (p.id === buyerId && payload.remainingMoney !== undefined) {
                  return { ...p, money: Number(payload.remainingMoney) }
                }
                if (prevOwnerId && p.id === prevOwnerId && payload.previousOwnerMoney !== undefined) {
                  return { ...p, money: Number(payload.previousOwnerMoney) }
                }
                return p
              }),
            }))
            if (payload.roomStatus === 'FINISHED') {
              void fetchSnapshot()
            }
            break
          }
          case 'PROPERTY_SOLD': {
            const sellerId = payload.sellerId || payload.playerId || message.senderId
            const sellerName = payload.playerName || resolveActorName(sellerId)
            const tileIdx = Number(payload.tileIndex)
            const tileName =
              payload.tileName ||
              (Number.isFinite(tileIdx) && tileIdx >= 0 ? BOARD_TILE_META[tileIdx]?.name : '') ||
              `Ô #${tileIdx}`
            const nextMoney = payload.remainingMoney ?? payload.playerMoney
            const nextDebt = payload.debt ?? payload.playerDebt
            showCenterEvent({
              key: `sell-${Date.now()}`,
              headline: `${sellerName || 'Người chơi'} đã bán ${tileName}`,
              tone: 'warn',
            })
            setGameState((prev) => ({
              ...prev,
              tiles:
                Number.isFinite(tileIdx) && tileIdx >= 0
                  ? prev.tiles.map((t) =>
                      t.index === tileIdx
                        ? { ...t, ownerId: null, houseCount: 0, hasHotel: false }
                        : t,
                    )
                  : prev.tiles,
              players: prev.players.map((p) =>
                p.id === sellerId
                  ? {
                      ...p,
                      ...(nextMoney !== undefined ? { money: Number(nextMoney) } : {}),
                      ...(nextDebt !== undefined ? { debt: Number(nextDebt) } : {}),
                    }
                  : p,
              ),
            }))
            break
          }
          case 'PROPERTY_UPGRADED': {
            if (payload.tileIndex !== undefined) {
              const upgraderId = payload.ownerId || message.senderId
              const upgraderName = resolveActorName(upgraderId)
              const tileName =
                payload.tileName || BOARD_TILE_META[Number(payload.tileIndex)]?.name || 'ô đất'
              const isRailroadUpg =
                payload.tileType === 'RAILROAD' || Number(payload.upgradeLevel ?? 0) > 0
              const levelLabel = isRailroadUpg
                ? `Ga cấp ${payload.upgradeLevel ?? 1}`
                : payload.hasHotel
                  ? 'Khách sạn'
                  : `Nhà cấp ${payload.houseCount ?? 1}`
              showCenterEvent({
                key: `upgrade-${Date.now()}`,
                headline: `${upgraderName} nâng cấp ${tileName}`,
                effects: [levelLabel],
                tone: 'success',
              })
              setGameState((prev) => ({
                ...prev,
                upgradeTileIndex:
                  payload.upgradeTileIndex !== undefined
                    ? Number(payload.upgradeTileIndex)
                    : isRailroadUpg || payload.hasHotel || Number(payload.houseCount ?? 0) >= 3
                      ? -1
                      : prev.upgradeTileIndex,
                upgradedThisTurn:
                  payload.upgradedThisTurn !== undefined
                    ? Boolean(payload.upgradedThisTurn)
                    : upgraderId === prev.currentPlayerId
                      ? true
                      : prev.upgradedThisTurn,
                tiles: prev.tiles.map((t) =>
                  t.index === payload.tileIndex
                    ? {
                        ...t,
                        houseCount: payload.houseCount ?? t.houseCount ?? 0,
                        hasHotel: Boolean(payload.hasHotel),
                        upgradeLevel:
                          payload.upgradeLevel !== undefined
                            ? Number(payload.upgradeLevel)
                            : t.upgradeLevel ?? 0,
                        buildingCost: payload.buildingCost ?? t.buildingCost,
                      }
                    : t,
                ),
                players: prev.players.map((p) =>
                  p.id === upgraderId && payload.remainingMoney !== undefined
                    ? { ...p, money: Number(payload.remainingMoney) }
                    : p,
                ),
              }))
              if (payload.roomStatus === 'FINISHED') {
                void fetchSnapshot()
              }
            }
            break
          }
          case 'RENT_PAID': {
            const payerName = resolveActorName(payload.payerId || message.senderId)
            const ownerName = resolveActorName(payload.ownerId)
            const text = `Trả ${formatMoney(payload.amount || 0)} tiền thuê cho ${ownerName}`
            appendOrShowCenterEffect(text, {
              fallbackHeadline: `${payerName} ${text}`,
              tone: 'warn',
              turnId: message.turnId ?? payload.turnId,
            })
            break
          }
          case 'TAX_PAID': {
            const payerName = resolveActorName(payload.playerId || message.senderId)
            const text = `Nộp ${formatMoney(payload.amount || 0)} (${payload.tileName || 'Thuế'})`
            appendOrShowCenterEffect(text, {
              fallbackHeadline: `${payerName}: ${text}`,
              tone: 'warn',
              turnId: message.turnId ?? payload.turnId,
            })
            if (payload.jackpotPool !== undefined) {
              setGameState((prev) => ({ ...prev, jackpotPool: Number(payload.jackpotPool) }))
            }
            break
          }
          case 'JACKPOT_CLAIMED': {
            const winnerName = resolveActorName(payload.playerId || message.senderId)
            const text = `Trúng Quỹ Độc Đắc +${formatMoney(payload.amount || 0)}!`
            appendOrShowCenterEffect(text, {
              fallbackHeadline: `${winnerName} ${text}`,
              tone: 'success',
              turnId: message.turnId ?? payload.turnId,
              durationMs: 4000,
            })
            if (payload.jackpotPool !== undefined) {
              setGameState((prev) => ({ ...prev, jackpotPool: Number(payload.jackpotPool) }))
            }
            break
          }
          case 'CARD_DRAWN': {
            const actorName = resolveActorName(payload.playerId || message.senderId)
            const desc = payload.description || payload.title || 'Rút thẻ'
            appendOrShowCenterEffect(`Thẻ: ${desc}`, {
              fallbackHeadline: `${actorName}: ${desc}`,
              tone: 'info',
              turnId: message.turnId ?? payload.turnId,
            })
            break
          }
          case 'DEBT_PENDING': {
            const debtorName = resolveActorName(payload.playerId || message.senderId)
            const text = `Cần bán đất để trả nợ ${formatMoney(payload.amount || 0)}`
            appendOrShowCenterEffect(text, {
              fallbackHeadline: `${debtorName}: ${text}`,
              tone: 'danger',
              turnId: message.turnId ?? payload.turnId,
            })
            break
          }
          case 'DEBT_SETTLED': {
            const debtorName = resolveActorName(payload.playerId || message.senderId)
            showCenterEvent({
              key: `settled-${Date.now()}`,
              headline: `${debtorName} đã trả xong nợ`,
              tone: 'success',
            })
            break
          }
          case 'PLAYER_BANKRUPT': {
            const bankruptName = resolveActorName(payload.playerId || message.senderId)
            const becameGhost = payload.becameGhost === true || payload.becameGhost === 'true'
            showCenterEvent({
              key: `bankrupt-${Date.now()}`,
              headline: becameGhost
                ? `👻 ${bankruptName} phá sản & hóa thành Bóng ma Báo thù!`
                : `${bankruptName} đã phá sản!`,
              tone: becameGhost ? 'ghost' : 'danger',
              durationMs: 4200,
            })
            void fetchSnapshot()
            break
          }
          case 'SPECIAL_EVENT_TRIGGERED': {
            const eventName = payload.eventName || payload.title || payload.eventId || 'Sự kiện đặc biệt'
            setGameState((prev) => ({
              ...prev,
              activeEvents: Array.isArray(payload.activeEvents)
                ? payload.activeEvents
                : prev.activeEvents,
              rentMultiplier:
                payload.rentMultiplier !== undefined
                  ? Number(payload.rentMultiplier)
                  : prev.rentMultiplier,
            }))
            showToast(`Sự kiện: ${eventName}`)
            break
          }
          case 'ITEM_USED': {
            const actorId = payload.actorId || payload.playerId || message.senderId || ''
            const actorName = payload.playerName || resolveActorName(actorId)
            const isAuto = payload.auto === true || payload.auto === 'true'
            const fxKey = `${Date.now()}-${Math.random().toString(36).slice(2, 7)}`
            setItemFx({
              key: fxKey,
              itemId: payload.itemId,
              itemName: payload.itemName || payload.itemId,
              actorId,
              actorName,
              targetPlayerId: payload.targetPlayerId || '',
              targetTileIndex:
                payload.targetTileIndex !== undefined && payload.targetTileIndex !== ''
                  ? Number(payload.targetTileIndex)
                  : null,
              tileIndex:
                payload.tileIndex !== undefined && payload.tileIndex !== ''
                  ? Number(payload.tileIndex)
                  : null,
              auto: isAuto,
            })
            if (isAuto) {
              appendOrShowCenterEffect(
                `🛡️ ${actorName} tự động kích hoạt ${payload.itemName || payload.itemId}!`,
                {
                  fallbackHeadline: `${actorName} dùng ${payload.itemName || payload.itemId}`,
                  tone: 'success',
                  turnId: message.turnId ?? payload.turnId,
                },
              )
            }
            if (itemFxTimerRef.current) {
              window.clearTimeout(itemFxTimerRef.current)
            }
            itemFxTimerRef.current = window.setTimeout(() => setItemFx(null), 2400)
            if (payload.upgradeTileIndex !== undefined || payload.buyoutTileIndex !== undefined) {
              setGameState((prev) => ({
                ...prev,
                upgradeTileIndex:
                  payload.upgradeTileIndex !== undefined
                    ? Number(payload.upgradeTileIndex)
                    : prev.upgradeTileIndex,
                buyoutTileIndex:
                  payload.buyoutTileIndex !== undefined
                    ? Number(payload.buyoutTileIndex)
                    : prev.buyoutTileIndex,
              }))
            }
            if (payload.roomStatus === 'FINISHED') {
              void fetchSnapshot()
            }
            break
          }
          case 'TURN_CHANGED': {
            setRolling(false)
            const eventTurnId = Number(
              payload.newTurnId ?? payload.currentTurnId ?? payload.turnId ?? message.turnId ?? 0,
            )
            if (eventTurnId <= 0 || eventTurnId >= gameStateRef.current.turnId) {
              syncTurnDeadline(payload, true)
            }
            setGameState((prev) => {
              if (eventTurnId > 0 && eventTurnId < prev.turnId) return prev
              const nextPhase =
                payload.actionPhase ||
                (payload.phase === 'TIMEOUT' ? 'AWAITING_ROLL' : payload.phase || prev.phase)
              return {
                ...prev,
                turnId: payload.newTurnId ?? message.turnId ?? prev.turnId,
                currentPlayerId: payload.currentPlayerId ?? prev.currentPlayerId,
                phase: nextPhase,
                botControl: Boolean(payload.botControl),
                roomStatus: payload.roomStatus || prev.roomStatus,
                lastDice: prev.lastDice,
                ghostInterrupt: null,
                upgradeTileIndex: -1,
                buyoutTileIndex: -1,
                upgradedThisTurn: false,
              }
            })
            break
          }
          case 'GAME_FINISHED': {
            setRolling(false)
            showToast('Ván đấu đã kết thúc!')
            if (Array.isArray(payload.players) && payload.players.length > 0) {
              applySnapshot({ ...payload, roomStatus: 'FINISHED', phase: 'FINISHED' })
            } else {
              void fetchSnapshot()
            }
            break
          }
          case 'ROOM_SETTINGS_UPDATED': {
            if (payload.settings || Array.isArray(payload.players)) {
              applySnapshot(payload)
            } else {
              void fetchSnapshot()
            }
            break
          }
          case 'END_VOTE_STARTED':
          case 'END_VOTE_UPDATED': {
            const voteObj = payload.endVote || payload
            setGameState((prev) => ({
              ...prev,
              endVote: {
                ...(prev.endVote || {}),
                ...voteObj,
                active: voteObj.active !== undefined ? Boolean(voteObj.active) : true,
              },
            }))
            if (message.type === 'END_VOTE_STARTED') {
              const initiatorName = resolveActorName(voteObj.initiatorId)
              showToast(`${initiatorName} đã mở biểu quyết kết thúc ván đấu!`)
            }
            break
          }
          case 'END_VOTE_PASSED': {
            setGameState((prev) => ({
              ...prev,
              endVote: prev.endVote ? { ...prev.endVote, active: false } : null,
            }))
            showToast('Biểu quyết kết thúc đã được thông qua (>50%)!')
            break
          }
          case 'END_VOTE_FAILED': {
            const cooldownRem = Number(payload.cooldownRoundsRemaining ?? 3)
            setGameState((prev) => ({
              ...prev,
              endVote: {
                ...(prev.endVote || {}),
                active: false,
                cooldownRoundsRemaining: cooldownRem,
              },
            }))
            showToast(`Biểu quyết không đạt >50%. Chờ ${cooldownRem} vòng hoàn chỉnh để thử lại.`)
            void fetchSnapshot()
            break
          }
          case 'ROOM_JOINED':
          case 'ROOM_LEFT': {
            if (payload.hostId) {
              setGameState((prev) => ({ ...prev, hostId: payload.hostId }))
            }
            if (gameStateRef.current.roomStatus === 'WAITING') {
              void fetchSnapshot()
            }
            break
          }
          case 'ROOM_DELETED': {
            sessionStorage.removeItem('activeRoomId')
            showToast('Phòng chơi đã giải tán.')
            navigate('/', { replace: true })
            break
          }
          case 'ERROR': {
            setRolling(false)
            const errText = payload.message || payload.error || 'Hành động bị từ chối.'
            showToast(errText)
            addLocalNotice(`Từ chối lệnh: ${errText}`)
            break
          }
          default:
            break
        }
      },
    })

    socketRef.current = socket
    return () => {
      socket.disconnect()
      socketRef.current = null
      setWsConnected(false)
    }
  }, [resolvedRoomId, playerId, applySnapshot, addLocalNotice, mergeServerTimeline, fetchSnapshot, showToast, showCenterEvent, appendOrShowCenterEffect, syncTurnDeadline, resolveActorName, navigate])

  // 4s fallback REST snapshot polling ONLY while WebSocket is disconnected
  useEffect(() => {
    if (wsConnected || !resolvedRoomId || !playerId) return undefined
    const timer = window.setInterval(() => {
      void fetchSnapshot()
    }, 4000)
    return () => window.clearInterval(timer)
  }, [wsConnected, resolvedRoomId, playerId, fetchSnapshot])

  // Continuously persist match log to Cache API / localStorage during play
  useEffect(() => {
    if (!resolvedRoomId) return
    if (gameState.roomStatus !== 'PLAYING' && gameState.roomStatus !== 'FINISHED') return
    const winnerObj = gameState.players.find((p) => p.id === gameState.winnerId)
    void saveMatchLog({
      roomId: resolvedRoomId,
      roomName: gameState.roomName,
      status: gameState.roomStatus,
      finished: gameState.roomStatus === 'FINISHED',
      turnId: gameState.turnId,
      completedRounds: gameState.completedRounds ?? 0,
      endlessMode: Boolean(gameState.settings?.endlessMode),
      winnerName: winnerObj?.name || gameState.winnerId || '',
      winReasonLabel: gameState.winReasonLabel || '',
      players: gameState.players,
      serverTimeline: Array.from(fullServerTimelineRef.current.values()),
      localNotices: fullLocalNoticesRef.current,
    })
  }, [
    resolvedRoomId,
    gameState.roomName,
    gameState.roomStatus,
    gameState.turnId,
    gameState.completedRounds,
    gameState.settings?.endlessMode,
    gameState.winnerId,
    gameState.winReasonLabel,
    gameState.players,
    serverTimeline,
    localNotices,
  ])

  const myPlayer = gameState.players.find((player) => player.id === playerId) || null
  const currentPlayer =
    gameState.players.find((player) => player.id === gameState.currentPlayerId) ||
    gameState.players[0] ||
    null

  const isWaiting = gameState.roomStatus === 'WAITING'
  const isPlaying = gameState.roomStatus === 'PLAYING'
  const isHost = Boolean(playerId) && gameState.hostId === playerId
  const canStartGame = isWaiting && isHost && gameState.players.length >= 2 && !startingGame

  const isMyTurn = isPlaying && Boolean(playerId) && gameState.currentPlayerId === playerId
  const isRollPhase = gameState.phase === 'AWAITING_ROLL' || gameState.phase === 'TIMEOUT'
  const isInJailTurn = isMyTurn && myPlayer?.status === 'IN_JAIL'
  const canRoll =
    isMyTurn &&
    isRollPhase &&
    (myPlayer?.status === 'ACTIVE' ||
      myPlayer?.status === 'IN_JAIL' ||
      myPlayer?.status === 'GHOST')
  const canPayBail =
    isMyTurn &&
    isRollPhase &&
    myPlayer?.status === 'IN_JAIL' &&
    (myPlayer?.money ?? 0) >= BAIL_AMOUNT
  const myTile = myPlayer
    ? gameState.tiles.find((tile) => tile.index === myPlayer.position) ||
      BOARD_TILE_META[myPlayer.position]
    : null
  const isPurchasableTile = Boolean(
    myTile &&
      PURCHASABLE_TYPES.has(myTile.type) &&
      (myTile.price ?? 0) > 0 &&
      !myTile.ownerId,
  )
  const canBuy =
    isMyTurn &&
    gameState.phase === 'AWAITING_DECISION' &&
    myPlayer?.status === 'ACTIVE' &&
    isPurchasableTile &&
    (myPlayer?.money ?? 0) >= (myTile?.price ?? 0)
  const upgradableTiles =
    isMyTurn &&
    gameState.phase === 'AWAITING_DECISION' &&
    myPlayer?.status === 'ACTIVE' &&
    (gameState.upgradeTileIndex ?? -1) >= 0
      ? gameState.tiles.filter((tile) => {
          if (
            tile.index !== gameState.upgradeTileIndex ||
            tile.ownerId !== playerId ||
            tile.mortgaged
          ) {
            return false
          }
          if (tile.type === 'STREET') {
            return !tile.hasHotel && (myPlayer?.money ?? 0) >= (tile.buildingCost || 50000)
          }
          if (tile.type === 'RAILROAD') {
            return (
              (tile.upgradeLevel ?? 0) < 3 &&
              (myPlayer?.money ?? 0) >= (tile.buildingCost || 100000)
            )
          }
          return false
        })
      : []
  const canUpgrade = upgradableTiles.length > 0
  const selectedUpgradeTile = upgradableTiles[0] || null
  const isRailroadUpgrade = selectedUpgradeTile?.type === 'RAILROAD'
  const nextUpgradeHouseLevel = selectedUpgradeTile ? (selectedUpgradeTile.houseCount ?? 0) + 1 : 1
  const nextStationLevel = selectedUpgradeTile ? (selectedUpgradeTile.upgradeLevel ?? 0) + 1 : 1
  const isHotelUpgrade = Boolean(
    selectedUpgradeTile &&
      selectedUpgradeTile.type === 'STREET' &&
      (selectedUpgradeTile.houseCount ?? 0) >= 3,
  )
  const upgradeTitleText = isRailroadUpgrade
    ? `Nâng cấp Nhà ga cấp ${nextStationLevel}/3`
    : isHotelUpgrade
      ? 'Nâng cấp lên Khách sạn'
      : `Xây nhà cấp ${nextUpgradeHouseLevel}/3`
  const upgradeQuickLabel = selectedUpgradeTile
    ? isRailroadUpgrade
      ? `Nâng ga ${nextStationLevel}/3 ($${Math.round((selectedUpgradeTile.buildingCost || 100000) / 1000)}K)`
      : isHotelUpgrade
        ? `Lên KS ($${Math.round((selectedUpgradeTile.buildingCost || 50000) / 1000)}K)`
        : `Xây nhà ${nextUpgradeHouseLevel}/3 ($${Math.round((selectedUpgradeTile.buildingCost || 50000) / 1000)}K)`
    : ''

  const buyoutCandidateTile =
    isMyTurn &&
    gameState.phase === 'AWAITING_DECISION' &&
    myPlayer?.status === 'ACTIVE' &&
    (gameState.buyoutTileIndex ?? -1) >= 0
      ? gameState.tiles.find(
          (tile) =>
            tile.index === gameState.buyoutTileIndex &&
            tile.type === 'STREET' &&
            Boolean(tile.ownerId) &&
            tile.ownerId !== playerId &&
            !tile.hasHotel &&
            !tile.frozen,
        ) || null
      : null
  const buyoutPrice = buyoutCandidateTile
    ? buyoutCandidateTile.buyoutPrice ||
      2 *
        ((buyoutCandidateTile.price || 0) +
          (buyoutCandidateTile.houseCount || 0) * (buyoutCandidateTile.buildingCost || 50000))
    : 0
  const canBuyout = Boolean(buyoutCandidateTile && (myPlayer?.money ?? 0) >= buyoutPrice)
  const isDebtSettlement =
    isMyTurn && gameState.phase === 'AWAITING_DEBT_SETTLEMENT' && (myPlayer?.debt ?? 0) > 0
  const myOwnedTilesForSale = isDebtSettlement
    ? gameState.tiles.filter((t) => t.ownerId === playerId)
    : []
  const highlightedPlayerId = hoveredPlayerId || pinnedPlayerId || null

  useEffect(() => {
    const prevMap = prevMoneyRef.current
    const updates = {}
    gameState.players.forEach((p) => {
      const curr = Number(p.money ?? 0)
      if (prevMap[p.id] !== undefined && prevMap[p.id] !== curr) {
        updates[p.id] = { diff: curr - prevMap[p.id], key: `${Date.now()}-${p.id}` }
      }
      prevMap[p.id] = curr
    })
    if (Object.keys(updates).length > 0) {
      setMoneyDeltas((prev) => ({ ...prev, ...updates }))
      const timer = window.setTimeout(() => {
        setMoneyDeltas((prev) => {
          const next = { ...prev }
          Object.keys(updates).forEach((id) => {
            if (next[id]?.key === updates[id].key) delete next[id]
          })
          return next
        })
      }, 1900)
      return () => window.clearTimeout(timer)
    }
    return undefined
  }, [gameState.players])
  const canEndTurn =
    isMyTurn &&
    (gameState.phase === 'AWAITING_DECISION' ||
      (isRollPhase && myPlayer?.status === 'IN_JAIL'))

  const activeTile = currentPlayer
    ? gameState.tiles.find((tile) => tile.index === currentPlayer.position) ||
      BOARD_TILE_META[currentPlayer.position]
    : null

  const myItems = Array.isArray(myPlayer?.items) ? myPlayer.items : []
  const timeoutSec = gameState.turnTimeoutSeconds || 30
  const turnTime = isPlaying
    ? Math.min(timeoutSec, Math.max(0, Math.ceil((turnDeadline - nowMs) / 1000)))
    : 0
  const orderRollCountdown =
    isPlaying && gameState.phase === 'ORDER_ROLLING'
      ? Math.min(
          30,
          Math.max(
            0,
            Math.ceil(
              ((gameState.orderRoll?.deadlineEpochMs
                ? gameState.orderRoll.deadlineEpochMs + clockSkewMs
                : turnDeadline) -
                nowMs) /
                1000,
            ),
          ),
        )
      : 0
  const ghostInterruptCountdown =
    isPlaying && gameState.phase === 'AWAITING_GHOST_INTERRUPT'
      ? Math.min(
          6,
          Math.max(
            0,
            Math.ceil(
              ((gameState.ghostInterrupt?.deadlineEpochMs
                ? gameState.ghostInterrupt.deadlineEpochMs + clockSkewMs
                : turnDeadline) -
                nowMs) /
                1000,
            ),
          ),
        )
      : 0

  // Client-side stuck-at-0s self-heal watchdog
  useEffect(() => {
    const activeTimer =
      gameState.phase === 'ORDER_ROLLING'
        ? orderRollCountdown
        : gameState.phase === 'AWAITING_GHOST_INTERRUPT'
          ? ghostInterruptCountdown
          : turnTime
    if (!isPlaying || activeTimer > 0) return undefined
    const timer = window.setTimeout(() => {
      void fetchSnapshot()
    }, 2500)
    return () => window.clearTimeout(timer)
  }, [isPlaying, gameState.phase, turnTime, orderRollCountdown, ghostInterruptCountdown, fetchSnapshot])

  const startGame = async () => {
    if (!canStartGame) return
    setStartingGame(true)
    try {
      const response = await api.post(
        `/api/v1/rooms/${encodeURIComponent(resolvedRoomId)}/start`,
        {},
      )
      if (response.data?.type === 'ERROR') {
        const errPayload = parseGamePayload(response.data)
        showToast(errPayload.message || errPayload.error || 'Không thể bắt đầu ván đấu.')
        return
      }
      await fetchSnapshot()
    } catch (error) {
      showToast(getApiError(error, 'Không thể bắt đầu ván đấu.'))
    } finally {
      setStartingGame(false)
    }
  }

  const humanCount = gameState.players.filter((p) => !p.isBot).length
  const currentBotCount = gameState.players.filter((p) => p.isBot).length
  const maxBotsAllowed = Math.max(0, (gameState.maxPlayers || 4) - Math.max(1, humanCount))
  const roomSettings = gameState.settings || DEFAULT_ROOM_SETTINGS
  const isEndlessMode = Boolean(roomSettings.endlessMode)
  const endVote = gameState.endVote || null
  const isEndVoteActive = Boolean(endVote?.active)
  const endVoteCooldown = Number(endVote?.cooldownRoundsRemaining ?? 0)
  const endVoteCountdown = isEndVoteActive
    ? Math.max(
        0,
        Math.ceil(
          ((endVote?.deadlineEpochMs ? endVote.deadlineEpochMs + clockSkewMs : nowMs + 30000) -
            nowMs) /
            1000,
        ),
      )
    : 0
  const yesVoterIds = Array.isArray(endVote?.yesVoterIds) ? endVote.yesVoterIds : []
  const noVoterIds = Array.isArray(endVote?.noVoterIds) ? endVote.noVoterIds : []
  const myEndVoteChoice = yesVoterIds.includes(playerId)
    ? 'YES'
    : noVoterIds.includes(playerId)
      ? 'NO'
      : null
  const isEligibleHumanVoter =
    isPlaying &&
    isEndlessMode &&
    Boolean(myPlayer) &&
    !myPlayer.isBot &&
    myPlayer.status !== 'BANKRUPT'
  const canStartEndVote = isEligibleHumanVoter && !isEndVoteActive && endVoteCooldown <= 0

  const updateRoomSettings = async (nextBotCount, nextSettingsPatch = {}) => {
    if (!isWaiting || !isHost || savingSettings) return
    const mergedSettings = {
      ...DEFAULT_ROOM_SETTINGS,
      ...roomSettings,
      ...nextSettingsPatch,
    }
    mergedSettings.maxTurns = Math.min(500, Math.max(20, Number(mergedSettings.maxTurns) || 80))
    setSavingSettings(true)
    try {
      const response = await api.post(
        `/api/v1/rooms/${encodeURIComponent(resolvedRoomId)}/settings`,
        {
          botCount: Number(nextBotCount),
          settings: mergedSettings,
        },
      )
      if (response.data?.type === 'ERROR') {
        const errPayload = parseGamePayload(response.data)
        showToast(errPayload.message || errPayload.error || 'Không thể cập nhật thiết lập phòng.')
        return
      }
      const payload = parseGamePayload(response.data)
      if (payload && (payload.settings || Array.isArray(payload.players))) {
        applySnapshot(payload)
      } else {
        await fetchSnapshot()
      }
    } catch (error) {
      showToast(getApiError(error, 'Không thể cập nhật thiết lập phòng.'))
    } finally {
      setSavingSettings(false)
    }
  }

  const startEndVote = () => {
    if (!canStartEndVote) return
    const sent = socketRef.current?.sendStartEndVote()
    if (!sent) {
      showToast('WebSocket chưa sẵn sàng.')
    }
  }

  const castEndVote = (agree) => {
    if (!isEndVoteActive || !isEligibleHumanVoter) return
    const sent = socketRef.current?.sendCastEndVote(agree)
    if (!sent) {
      showToast('WebSocket chưa sẵn sàng.')
    }
  }

  const rollDice = () => {
    if (!canRoll || rolling) return
    setRolling(true)
    const sent = socketRef.current?.sendRoll(gameState.turnId)
    if (!sent) {
      setRolling(false)
      showToast('WebSocket chưa sẵn sàng. Vui lòng thử lại sau giây lát.')
    }
  }

  const buyProperty = () => {
    if (!canBuy || !myPlayer) return
    const sent = socketRef.current?.sendBuy(gameState.turnId, myPlayer.position)
    if (!sent) {
      showToast('WebSocket chưa sẵn sàng.')
    }
  }

  const buyoutProperty = () => {
    if (!canBuyout || !buyoutCandidateTile) return
    const sent = socketRef.current?.sendBuyout(gameState.turnId, buyoutCandidateTile.index)
    if (!sent) {
      showToast('WebSocket chưa sẵn sàng.')
    }
  }

  const upgradeProperty = (tileIndexOverride) => {
    if (!canUpgrade) return
    const hasExplicitIndex =
      typeof tileIndexOverride === 'number' || typeof tileIndexOverride === 'string'
    const targetIdx = hasExplicitIndex
      ? Number(tileIndexOverride)
      : selectedUpgradeTile?.index
    if (targetIdx === undefined || targetIdx === null || Number.isNaN(targetIdx)) return
    const sent = socketRef.current?.sendUpgrade(gameState.turnId, targetIdx)
    if (!sent) {
      showToast('WebSocket chưa sẵn sàng.')
    }
  }

  const payBail = () => {
    if (!canPayBail) return
    const sent = socketRef.current?.sendPayBail(gameState.turnId)
    if (!sent) {
      showToast('WebSocket chưa sẵn sàng.')
    }
  }

  const endTurn = () => {
    if (!canEndTurn) return
    const sent = socketRef.current?.sendEndTurn(gameState.turnId)
    if (!sent) {
      showToast('WebSocket chưa sẵn sàng.')
    }
  }

  const leaveRoom = async () => {
    if (leaving) return
    setLeaving(true)
    try {
      await api.post(`/api/v1/rooms/${encodeURIComponent(resolvedRoomId)}/leave`, {})
    } catch {
      // Vẫn thoát về sảnh nếu phòng đã đóng trên server
    } finally {
      sessionStorage.removeItem('activeRoomId')
      socketRef.current?.disconnect()
      navigate('/', { replace: true })
    }
  }

  const confirmSurrender = async () => {
    if (surrendering) return
    setSurrendering(true)
    try {
      await api.post(`/api/v1/rooms/${encodeURIComponent(resolvedRoomId)}/surrender`, {})
      sessionStorage.removeItem('activeRoomId')
      socketRef.current?.disconnect()
      navigate('/', { replace: true })
    } catch (error) {
      showToast(getApiError(error, 'Không thể đầu hàng lúc này.'))
      setSurrenderModal(false)
    } finally {
      setSurrendering(false)
    }
  }

  const handleOrderRoll = () => {
    const sent = socketRef.current?.sendOrderRoll()
    if (!sent) {
      showToast('WebSocket chưa sẵn sàng.')
    }
  }

  const handleGhostNudge = (turnId, delta) => {
    const sent = socketRef.current?.sendGhostNudgeDice(turnId ?? gameState.turnId, delta)
    if (!sent) {
      showToast('WebSocket chưa sẵn sàng.')
    }
  }

  const handleGhostPass = (turnId) => {
    const sent = socketRef.current?.sendGhostPassInterrupt(turnId ?? gameState.turnId)
    if (!sent) {
      showToast('WebSocket chưa sẵn sàng.')
    }
  }

  const handleSelectGhostCurse = (curseEffect) => {
    const sent = socketRef.current?.sendGhostSelectCurse(curseEffect)
    if (!sent) {
      showToast('WebSocket chưa sẵn sàng.')
    }
  }

  const handleCopyRoomId = () => {
    if (navigator.clipboard?.writeText) {
      navigator.clipboard
        .writeText(resolvedRoomId)
        .then(() => {
          showToast(`Đã sao chép mã phòng: ${resolvedRoomId}`)
        })
        .catch(() => {
          showToast(`Mã phòng: ${resolvedRoomId}`)
        })
    } else {
      showToast(`Mã phòng: ${resolvedRoomId}`)
    }
  }

  const openOrUseItem = (item) => {
    if (item.id === 'RENT_SHIELD' || item.triggerPhase === 'PASSIVE') {
      showToast(`${item.name} tự động kích hoạt khi bạn trả tiền thuê.`)
      return
    }
    if (!isMyTurn || !isItemPhaseCompatible(gameState.phase, item.triggerPhase)) {
      showToast(`Vật phẩm "${item.name}" chỉ dùng được ở pha ${item.triggerPhase}.`)
      return
    }
    const meta = ITEM_UI_META[item.id] || { contextType: 'none' }
    if (item.id === 'FORTUNE_SWAP') {
      const swapOpponents = gameState.players.filter(
        (p) => p.id !== playerId && p.status === 'ACTIVE',
      )
      if (swapOpponents.length === 0) {
        showToast('Không có đối thủ nào đang tự do ngoài tù để hoán đổi vị trí.')
        return
      }
      if (swapOpponents.length === 1) {
        const sent = socketRef.current?.sendItem(gameState.turnId, item.id, {
          targetPlayerId: swapOpponents[0].id,
        })
        if (!sent) showToast('WebSocket chưa sẵn sàng.')
        return
      }
      setTargetPlayerId(swapOpponents[0].id)
      setPendingItem(item)
      return
    }
    if (meta.contextType === 'none') {
      const sent = socketRef.current?.sendItem(gameState.turnId, item.id, {})
      if (!sent) showToast('WebSocket chưa sẵn sàng.')
      return
    }

    if (meta.contextType === 'targetPlayerId') {
      const firstOpponent = gameState.players.find(
        (p) => p.id !== playerId && p.status === 'ACTIVE',
      )
      if (!firstOpponent) {
        showToast('Không có người chơi mục tiêu hợp lệ.')
        return
      }
      setTargetPlayerId(firstOpponent.id)
    } else if (meta.contextType === 'targetTileIndex') {
      const candidates = getTargetableTiles(
        item.id,
        gameState.tiles,
        playerId,
        myPlayer?.money ?? 0,
      )
      if (candidates.length === 0) {
        showToast(
          item.id === 'DYNAMITE'
            ? 'Đối thủ chưa có nhà hoặc khách sạn nào để phá hủy.'
            : 'Chưa có tài sản đối thủ phù hợp để thu mua.',
        )
        return
      }
      setTargetTileIndex(String(candidates[0].index))
    }
    setPendingItem(item)
  }

  const submitPendingItem = (event) => {
    event?.preventDefault?.()
    if (!pendingItem) return
    const meta = ITEM_UI_META[pendingItem.id] || { contextType: 'none' }
    const context = {}
    if (meta.contextType === 'desiredDiceValue') {
      context.desiredDiceValue = Number(desiredDiceValue)
    } else if (meta.contextType === 'targetPlayerId') {
      if (!targetPlayerId) {
        showToast('Không có người chơi mục tiêu hợp lệ.')
        return
      }
      context.targetPlayerId = targetPlayerId
    } else if (meta.contextType === 'targetTileIndex') {
      if (targetTileIndex === '') {
        showToast('Không có ô đất mục tiêu hợp lệ.')
        return
      }
      context.targetTileIndex = Number(targetTileIndex)
    }

    const sent = socketRef.current?.sendItem(gameState.turnId, pendingItem.id, context)
    if (!sent) {
      showToast('WebSocket chưa sẵn sàng.')
      return
    }
    setPendingItem(null)
  }

  const statusHeadline = isWaiting
    ? `Phòng chờ (${gameState.players.length}/${gameState.maxPlayers})`
    : currentPlayer
      ? currentPlayer.id === playerId
        ? 'Lượt của BẠN — Hãy hành động!'
        : `Đang chờ ${currentPlayer.name} (P${currentPlayer.seatNumber || 1})`
      : 'Đang đồng bộ...'

  const activeOpponents = gameState.players.filter(
    (p) => p.id !== playerId && p.status === 'ACTIVE',
  )
  const targetableTiles = pendingItem
    ? getTargetableTiles(pendingItem.id, gameState.tiles, playerId, myPlayer?.money ?? 0)
    : []

  const timelineEntries = [
    ...serverTimeline
      .slice()
      .sort((a, b) => b.id - a.id)
      .map((e) => ({ ...e, key: `srv-${e.id}`, isLocal: false })),
    ...localNotices,
  ]
    .sort((a, b) => {
      if (!a.isLocal && !b.isLocal) return b.id - a.id
      if (b.ts !== a.ts) return b.ts - a.ts
      return a.isLocal ? -1 : 1
    })
    .slice(0, 60)

  const computedItems = myItems.map((item) => {
    const isPassive = item.id === 'RENT_SHIELD' || item.triggerPhase === 'PASSIVE'
    const phaseOk = isItemPhaseCompatible(gameState.phase, item.triggerPhase)
    const inJailOrDebt = myPlayer?.status === 'IN_JAIL' || (myPlayer?.debt ?? 0) > 0
    const needsActiveOpponent =
      item.id === 'ARREST_WARRANT' || item.id === 'FORTUNE_SWAP'
    const needsTargetTile =
      item.id === 'DYNAMITE' || item.id === 'HOSTILE_TAKEOVER'
    const availableTargetTiles = needsTargetTile
      ? getTargetableTiles(item.id, gameState.tiles, playerId, myPlayer?.money ?? 0)
      : []
    const hasValidTarget = needsActiveOpponent
      ? activeOpponents.length > 0
      : needsTargetTile
        ? availableTargetTiles.length > 0
        : true
    const usable = !isPassive && isMyTurn && phaseOk && !inJailOrDebt && hasValidTarget
    let reason = ''
    if (isPassive) {
      reason = 'Tự động kích hoạt khi trả tiền thuê'
    } else if (!isMyTurn) {
      reason = 'Chưa tới lượt của bạn'
    } else if (myPlayer?.status === 'IN_JAIL') {
      reason = 'Không thể dùng vật phẩm khi đang ở tù'
    } else if ((myPlayer?.debt ?? 0) > 0) {
      reason = 'Cần trả hết nợ trước khi dùng vật phẩm'
    } else if (!phaseOk) {
      reason = `Chỉ dùng ở pha ${item.triggerPhase}`
    } else if (needsActiveOpponent && activeOpponents.length === 0) {
      reason = 'Không có đối thủ đang tự do ngoài tù'
    } else if (item.id === 'DYNAMITE' && availableTargetTiles.length === 0) {
      reason = 'Đối thủ chưa có nhà hoặc khách sạn nào'
    } else if (item.id === 'HOSTILE_TAKEOVER' && availableTargetTiles.length === 0) {
      reason = 'Chưa có tài sản đối thủ đủ ngân sách thu mua'
    }
    return {
      id: item.id,
      name: item.name,
      description: item.description || '',
      triggerPhase: item.triggerPhase,
      usable,
      reason,
    }
  })

  const itemControls = {
    items: computedItems,
    pendingItem,
    targetableTileIndices: targetableTiles.map((t) => t.index),
    desiredDiceValue,
    setDesiredDiceValue,
    opponents: activeOpponents.map((p) => ({ id: p.id, name: p.name, color: p.color })),
    targetPlayerId,
    setTargetPlayerId,
    onUse: openOrUseItem,
    onSubmit: submitPendingItem,
    onCancel: () => setPendingItem(null),
    onTargetTile: (tileIndex) => {
      if (!pendingItem) return
      const sent = socketRef.current?.sendItem(gameState.turnId, pendingItem.id, {
        targetTileIndex: Number(tileIndex),
      })
      if (!sent) {
        showToast('WebSocket chưa sẵn sàng.')
        return
      }
      setPendingItem(null)
    },
  }

  return (
    <main className="party-game">
      <header className="party-topbar">
        <div className="party-brand">
          <div className="party-logo">
            <Dices size={20} />
          </div>
          <div>
            <div>
              MONOPOLY <b>PARTY</b>
            </div>
            <small>Server Authoritative</small>
          </div>
        </div>

        <div className="party-room-tools">
          <div className="room-pill">
            <button
              type="button"
              className="copy-room-btn"
              onClick={handleCopyRoomId}
              title="Sao chép mã phòng"
            >
              <b>
                <i />
                {resolvedRoomId}
              </b>
              <Copy size={12} />
            </button>
            <span>•</span>
            <span className="room-pill-name" title={gameState.roomName}>
              <MapPin size={13} />
              {gameState.roomName}
            </span>
            {gameState.hasPassword && (
              <span className="room-pill-tag" title="Phòng có mật khẩu">
                <Lock size={11} />
              </span>
            )}
            {isEndlessMode && (
              <span className="room-pill-tag endless" title="Chế độ Vô tận">
                <InfinityIcon size={11} />
                Endless
              </span>
            )}
            <em className={wsConnected ? 'ws-online' : 'ws-offline'}>
              {wsConnected ? <Wifi size={12} /> : <WifiOff size={12} />}
              {wsConnected
                ? 'WS Online'
                : wsStatus === 'reconnecting'
                  ? 'Đang kết nối lại...'
                  : 'Đang kết nối...'}
            </em>
          </div>
          <button
            type="button"
            className="icon-button"
            onClick={fetchSnapshot}
            title="Đồng bộ lại trạng thái"
            aria-label="Đồng bộ lại trạng thái"
          >
            <RefreshCw size={15} className={loadingSnapshot ? 'spin' : ''} />
          </button>
          {isEligibleHumanVoter && (
            <button
              type="button"
              className="endless-vote-trigger"
              onClick={startEndVote}
              disabled={!canStartEndVote}
              title={
                endVoteCooldown > 0
                  ? `Cần chờ ${endVoteCooldown} vòng hoàn chỉnh nữa`
                  : isEndVoteActive
                    ? 'Đang có cuộc biểu quyết diễn ra'
                    : 'Đề xuất biểu quyết kết thúc ván đấu (>50% đồng ý)'
              }
            >
              <Vote size={14} />
              <span>
                {isEndVoteActive
                  ? 'Đang biểu quyết...'
                  : endVoteCooldown > 0
                    ? `Chờ ${endVoteCooldown} vòng nữa`
                    : 'Kết thúc ván đấu'}
              </span>
            </button>
          )}
          {isPlaying && myPlayer?.status !== 'BANKRUPT' && (
            <button
              type="button"
              className="surrender-button"
              onClick={() => setSurrenderModal(true)}
              disabled={surrendering || leaving}
              title="Đầu hàng và kết thúc tham gia trận đấu"
            >
              <Flag size={14} />
              <span>Đầu hàng</span>
            </button>
          )}
          <button
            type="button"
            className="leave-button"
            onClick={leaveRoom}
            disabled={leaving}
            title={isPlaying ? 'Thoát ra sảnh (vẫn giữ chỗ trong ván)' : 'Rời khỏi phòng chờ'}
          >
            <LogOut size={15} />
            <span>
              {leaving
                ? 'Đang thoát...'
                : isPlaying
                  ? 'Thoát phòng'
                  : 'Rời phòng'}
            </span>
          </button>
        </div>
      </header>

      {isWaiting && (
        <>
          <section className="waiting-banner">
            <div className="waiting-banner-info">
              <span className="waiting-pill">PHÒNG CHỜ • {gameState.players.length}/{gameState.maxPlayers} NGƯỜI CHƠI</span>
              <h2>{gameState.roomName} ({resolvedRoomId})</h2>
              <p>
                {isHost
                  ? gameState.players.length >= 2
                    ? 'Đã đủ người chơi. Bạn là chủ phòng — nhấn "Bắt đầu ván đấu" để khởi động!'
                    : 'Đang chờ thêm ít nhất 1 người chơi nữa tham gia để có thể bắt đầu.'
                  : 'Đang chờ chủ phòng bắt đầu ván đấu...'}
              </p>
            </div>
            <button
              type="button"
              className="primary start-game-btn"
              disabled={!canStartGame}
              onClick={startGame}
            >
              <Play size={16} />
              {startingGame ? 'Đang bắt đầu...' : 'Bắt đầu ván đấu'}
            </button>
          </section>

          <section className="room-settings-panel" aria-label="Thiết lập phòng">
            <div className="room-settings-head">
              <div>
                <SlidersHorizontal size={15} />
                <h3>Thiết lập phòng</h3>
              </div>
              <span className="room-settings-role">
                {savingSettings
                  ? 'Đang lưu...'
                  : isHost
                    ? 'Chủ phòng có thể chỉnh sửa'
                    : 'Chỉ chủ phòng mới có thể thay đổi (Chỉ xem)'}
              </span>
            </div>
            <div className="room-settings-grid">
              <label className="room-setting-field">
                <span>Số lượng Bot (0–{maxBotsAllowed})</span>
                <select
                  value={currentBotCount}
                  disabled={!isHost || savingSettings}
                  onChange={(event) =>
                    void updateRoomSettings(Number(event.target.value), {})
                  }
                >
                  {Array.from({ length: maxBotsAllowed + 1 }, (_, i) => (
                    <option value={i} key={i}>
                      {i === 0 ? 'Không có Bot' : `${i} Bot`}
                    </option>
                  ))}
                </select>
              </label>

              <label className="room-setting-toggle endless-toggle">
                <input
                  type="checkbox"
                  checked={isEndlessMode}
                  disabled={!isHost || savingSettings}
                  onChange={(event) =>
                    void updateRoomSettings(currentBotCount, {
                      endlessMode: event.target.checked,
                    })
                  }
                />
                <span>
                  <strong>Chế độ Vô tận (Endless Mode)</strong>
                  <small>Bỏ giới hạn lượt, kết thúc bằng biểu quyết &gt;50%</small>
                </span>
              </label>

              <label className="room-setting-toggle">
                <input
                  type="checkbox"
                  checked={Boolean(roomSettings.winTwoHotelMonopolies)}
                  disabled={!isHost || savingSettings}
                  onChange={(event) =>
                    void updateRoomSettings(currentBotCount, {
                      winTwoHotelMonopolies: event.target.checked,
                    })
                  }
                />
                <span>
                  <strong>Thắng 2 Khách sạn độc quyền</strong>
                  <small>Sở hữu khách sạn ở 2 cụm màu khác nhau</small>
                </span>
              </label>

              <label className="room-setting-toggle">
                <input
                  type="checkbox"
                  checked={Boolean(roomSettings.winThreeRailroads)}
                  disabled={!isHost || savingSettings}
                  onChange={(event) =>
                    void updateRoomSettings(currentBotCount, {
                      winThreeRailroads: event.target.checked,
                    })
                  }
                />
                <span>
                  <strong>Thắng 3 Nhà ga</strong>
                  <small>Sở hữu từ 3 nhà ga trở lên</small>
                </span>
              </label>

              <label className="room-setting-toggle">
                <input
                  type="checkbox"
                  checked={Boolean(roomSettings.winThreeColorMonopolies)}
                  disabled={!isHost || savingSettings}
                  onChange={(event) =>
                    void updateRoomSettings(currentBotCount, {
                      winThreeColorMonopolies: event.target.checked,
                    })
                  }
                />
                <span>
                  <strong>Thắng 3 cụm màu</strong>
                  <small>Sở hữu đủ 3 cụm màu độc quyền</small>
                </span>
              </label>

              <div className="room-setting-toggle turn-limit-box">
                <label className="turn-limit-check">
                  <input
                    type="checkbox"
                    checked={!isEndlessMode && Boolean(roomSettings.winTurnLimit)}
                    disabled={!isHost || savingSettings || isEndlessMode}
                    onChange={(event) =>
                      void updateRoomSettings(currentBotCount, {
                        winTurnLimit: event.target.checked,
                      })
                    }
                  />
                  <span>
                    <strong>Giới hạn số lượt</strong>
                    <small>
                      {isEndlessMode
                        ? 'Tự tắt khi bật Endless Mode'
                        : 'So tài sản khi chạm mốc lượt'}
                    </small>
                  </span>
                </label>
                {!isEndlessMode && roomSettings.winTurnLimit && (
                  <input
                    type="number"
                    className="max-turns-input"
                    min={20}
                    max={500}
                    value={roomSettings.maxTurns ?? 80}
                    disabled={!isHost || savingSettings}
                    onChange={(event) =>
                      void updateRoomSettings(currentBotCount, {
                        maxTurns: Number(event.target.value),
                      })
                    }
                    aria-label="Số lượt tối đa"
                  />
                )}
              </div>
            </div>
          </section>
        </>
      )}

      {isPlaying && isEndVoteActive && (
        <section className="end-vote-banner" role="region" aria-label="Biểu quyết kết thúc ván đấu">
          <div className="end-vote-info">
            <div className="end-vote-badge">
              <Vote size={15} />
              <span>BIỂU QUYẾT KẾT THÚC VÁN ĐẤU</span>
              <b>{endVoteCountdown}s</b>
            </div>
            <p>
              <strong>
                {gameState.players.find((p) => p.id === endVote.initiatorId)?.name ||
                  endVote.initiatorId ||
                  'Người chơi'}
              </strong>{' '}
              đề xuất kết thúc ván đấu •{' '}
              <b>
                {endVote.yesCount ?? 0}/{endVote.totalVoters ?? 0}
              </b>{' '}
              đồng ý (cần &gt; 50%)
            </p>
          </div>
          {isEligibleHumanVoter && (
            <div className="end-vote-actions">
              <button
                type="button"
                className={`end-vote-btn yes ${myEndVoteChoice === 'YES' ? 'selected' : ''}`}
                disabled={myEndVoteChoice === 'YES'}
                onClick={() => castEndVote(true)}
              >
                <Check size={15} />
                Đồng ý kết thúc
              </button>
              <button
                type="button"
                className={`end-vote-btn no ${myEndVoteChoice === 'NO' ? 'selected' : ''}`}
                disabled={myEndVoteChoice === 'NO'}
                onClick={() => castEndVote(false)}
              >
                <X size={15} />
                Tiếp tục chơi
              </button>
            </div>
          )}
        </section>
      )}

      <div className="party-layout">
        <aside className="left-panel">
          <section className="glass-card turn-card">
            <div className="card-title">
              <span>
                <Sparkles size={14} />
                Lượt hiện tại
              </span>
              <b>
                <Timer size={14} />
                {isPlaying ? `${turnTime}s` : 'Chờ'}
              </b>
            </div>
            {currentPlayer ? (
              <div className="active-player">
                <div
                  className="active-avatar"
                  style={{ background: `linear-gradient(135deg,${currentPlayer.color},#7c3aed)` }}
                >
                  {currentPlayer.avatar}
                </div>
                <div>
                  <h3>
                    {currentPlayer.name}
                    {currentPlayer.id === playerId && <em>BẠN</em>}
                  </h3>
                  <p>
                    <i />
                    {describePhase(gameState.roomStatus, gameState.phase)}
                  </p>
                </div>
              </div>
            ) : (
              <p className="muted-panel-text">Đang tải thông tin lượt...</p>
            )}
          </section>

          <section className="glass-card players-card">
            <div className="card-title">
              <span>
                <Users size={14} />
                Người chơi ({gameState.players.length}/{gameState.maxPlayers})
              </span>
              <b>
                {isEndlessMode
                  ? `Turn #${gameState.turnId} • Vô tận`
                  : `Turn #${gameState.turnId}/${gameState.maxTurns || 80}`}
              </b>
            </div>
            <div className="players-list">
              {gameState.players.map((player) => {
                const isTurn = isPlaying && player.id === gameState.currentPlayerId
                const tileAt =
                  gameState.tiles.find((t) => t.index === player.position) ||
                  BOARD_TILE_META[player.position]
                const ownedCount =
                  Array.isArray(player.ownedTiles)
                    ? player.ownedTiles.length
                    : player.ownedCount ?? 0
                const afkTurns = Number(player.consecutiveAfkTurns ?? 0)
                const isGhostPlayer = player.status === 'GHOST'
                const playerItems = Array.isArray(player.items) ? player.items.slice(0, 5) : []
                return (
                  <div
                    className={`player-row ${isTurn ? 'is-current' : ''} ${player.status === 'BANKRUPT' ? 'is-bankrupt' : ''} ${isGhostPlayer ? 'is-ghost' : ''} ${highlightedPlayerId === player.id ? 'is-highlighted' : ''}`}
                    key={player.id}
                    onMouseEnter={() => setHoveredPlayerId(player.id)}
                    onMouseLeave={() => setHoveredPlayerId((prev) => (prev === player.id ? null : prev))}
                    onClick={() =>
                      setPinnedPlayerId((prev) => (prev === player.id ? null : player.id))
                    }
                  >
                    <div className="player-row-main">
                      <div className="player-info">
                        <div className="player-avatar" style={{ background: player.color }}>
                          {isGhostPlayer ? '👻' : player.avatar}
                        </div>
                        <div>
                          <h4>
                            <em className="player-seat-badge">P{player.seatNumber}</em>
                            {player.name}
                            {player.id === gameState.hostId && ' ★'}
                            {player.id === playerId && ' (Bạn)'}
                            {player.isBot && ' [Bot]'}
                            {isTurn && <i />}
                          </h4>
                          <p>
                            <Home size={10} style={{ display: 'inline', verticalAlign: '-1px', marginRight: 3 }} />
                            {ownedCount} đất <b className="meta-dot">•</b>{' '}
                            {player.status === 'IN_JAIL'
                              ? `Trong tù (${player.turnsInJail ?? 0}/3)`
                              : player.status === 'BANKRUPT'
                                ? 'Phá sản'
                                : isGhostPlayer
                                  ? `Bóng ma • ${tileAt?.name || `Ô #${player.position}`}`
                                  : tileAt?.name || `Ô #${player.position}`}
                          </p>
                          {(isGhostPlayer || (afkTurns > 0 && player.status !== 'BANKRUPT')) && (
                            <div className="player-badges-row">
                              {isGhostPlayer && (
                                <span className="badge-ghost">
                                  👻 Bóng ma • Oán hận: {player.grudgePoints ?? 0}
                                </span>
                              )}
                              {afkTurns > 0 && player.status !== 'BANKRUPT' && (
                                <span className="badge-afk">AFK {afkTurns}/10</span>
                              )}
                            </div>
                          )}
                        </div>
                      </div>
                      <strong>
                        {formatMoney(player.money ?? 0)}
                        {moneyDeltas[player.id] && (
                          <span
                            key={moneyDeltas[player.id].key}
                            className={`money-delta ${moneyDeltas[player.id].diff >= 0 ? 'pos' : 'neg'}`}
                          >
                            {moneyDeltas[player.id].diff >= 0 ? '+' : ''}
                            {formatMoney(moneyDeltas[player.id].diff)}
                          </span>
                        )}
                      </strong>
                    </div>
                    <div
                      className="player-inv-slots"
                      aria-label={`Kho đồ của ${player.name} (${playerItems.length}/5)`}
                    >
                      {Array.from({ length: 5 }, (_, slotIdx) => {
                        const item = playerItems[slotIdx]
                        if (!item) {
                          return (
                            <span
                              key={`empty-${slotIdx}`}
                              className="player-inv-slot is-empty"
                              title={`Ô kho đồ ${slotIdx + 1}/5 (Trống)`}
                            />
                          )
                        }
                        const meta = ITEM_UI_META[item.id] || {
                          label: item.name || item.id,
                          tone: 'rose',
                        }
                        const tooltip = item.description
                          ? `${item.name || meta.label}: ${item.description}`
                          : item.name || meta.label
                        return (
                          <span
                            key={`${item.id}-${slotIdx}`}
                            className={`player-inv-slot is-filled tone-${meta.tone}`}
                            title={tooltip}
                          >
                            <ItemIcon itemId={item.id} size={13} />
                          </span>
                        )
                      })}
                    </div>
                  </div>
                )
              })}
            </div>
          </section>

          <section className="glass-card log-card">
            <div className="card-title">
              <span>
                <ScrollText size={14} />
                Nhật ký ván đấu
              </span>
            </div>
            <div className="game-logs">
              {timelineEntries.length === 0 ? (
                <p>Chưa có sự kiện nào trong phiên này.</p>
              ) : (
                timelineEntries.map((entry) => {
                  const timeLabel = new Date(entry.ts).toLocaleTimeString('vi-VN', {
                    hour12: false,
                  })
                  return (
                    <p className={entry.isLocal ? 'log-local' : ''} key={entry.key}>
                      [{timeLabel}] {entry.message}
                    </p>
                  )
                })
              )}
            </div>
          </section>
        </aside>

        <section className="board-stage">
          <Board
            tiles={gameState.tiles}
            players={gameState.players}
            currentPlayerId={gameState.currentPlayerId}
            myPlayerId={playerId}
            dice={gameState.lastDice}
            canRoll={canRoll}
            rolling={rolling}
            isInJail={isInJailTurn}
            turnsInJail={myPlayer?.turnsInJail ?? 0}
            onRoll={rollDice}
            isMyTurn={isMyTurn}
            canBuy={canBuy}
            buyPrice={myTile?.price ?? 0}
            onBuy={buyProperty}
            canBuyout={canBuyout}
            buyoutPrice={buyoutPrice}
            onBuyout={buyoutProperty}
            canUpgrade={canUpgrade}
            upgradeCost={selectedUpgradeTile?.buildingCost || 50000}
            upgradeQuickLabel={upgradeQuickLabel}
            onUpgrade={upgradeProperty}
            upgradableTileIndices={upgradableTiles.map((t) => t.index)}
            onUpgradeTile={(idx) => upgradeProperty(idx)}
            canPayBail={canPayBail}
            onPayBail={payBail}
            canEndTurn={canEndTurn}
            onEndTurn={endTurn}
            botControl={gameState.botControl}
            roomStatus={gameState.roomStatus}
            phase={gameState.phase}
            statusHeadline={statusHeadline}
            activeEvents={gameState.activeEvents}
            rentMultiplier={gameState.rentMultiplier}
            jackpotPool={gameState.jackpotPool}
            itemControls={itemControls}
            itemFx={itemFx}
            highlightedPlayerId={highlightedPlayerId}
            sellableTileIndices={myOwnedTilesForSale.map((t) => t.index)}
            forcedDiceValue={gameState.forcedDiceValue ?? null}
            lastRollerName={lastRollerName}
            centerEvent={centerEvent}
            orderRoll={gameState.orderRoll}
            orderRollCountdown={orderRollCountdown}
            onOrderRoll={handleOrderRoll}
            ghostInterrupt={gameState.ghostInterrupt}
            ghostInterruptCountdown={ghostInterruptCountdown}
            onGhostNudge={handleGhostNudge}
            onGhostPass={handleGhostPass}
          />
          <div className="status-pill">
            <div>
              <i />
              <span>
                {describePhase(gameState.roomStatus, gameState.phase)}
                {activeTile && (
                  <>
                    {' '}
                    • Đang ở ô <b>{activeTile.name}</b>
                  </>
                )}
              </span>
            </div>
            <b>
              Quỹ: {formatMoney(gameState.jackpotPool || 100000)} •{' '}
              {isEndlessMode
                ? `Turn #${gameState.turnId} (Vô tận)`
                : `Turn #${gameState.turnId}/${gameState.maxTurns || 80}`}
            </b>
          </div>
        </section>

        <aside className="right-panel">
          {myPlayer?.status === 'GHOST' && (
            <section className="glass-card ghost-hud-card" aria-label="Bảng điều khiển Bóng ma Báo thù">
              <div className="card-title">
                <span>
                  <Ghost size={14} style={{ color: '#e9d5ff' }} />
                  Bóng ma Báo thù
                </span>
                <b style={{ color: '#e9d5ff' }}>Oán hận: {myPlayer.grudgePoints ?? 0}/10</b>
              </div>
              <div className="ghost-hud-meta">
                <div>
                  <span>Kẻ thù (Nemesis)</span>
                  <strong>
                    {myPlayer.nemesisId
                      ? gameState.players.find((p) => p.id === myPlayer.nemesisId)?.name ||
                        myPlayer.nemesisId
                      : 'Tất cả đối thủ'}
                  </strong>
                </div>
                <div className="ghost-grudge-bar">
                  <i style={{ width: `${Math.min(100, ((myPlayer.grudgePoints ?? 0) / 10) * 100)}%` }} />
                </div>
              </div>
              <div className="ghost-curse-options">
                <button
                  type="button"
                  className={`ghost-curse-option ${(myPlayer.ghostCursePreference || 'RENT_HALVED') === 'RENT_HALVED' ? 'is-active' : ''}`}
                  onClick={() => handleSelectGhostCurse('RENT_HALVED')}
                >
                  <span>Ám giảm 50% tiền thuê (2 lượt)</span>
                  <small>Giảm một nửa tiền thuê đất đối thủ thu được</small>
                </button>
                <button
                  type="button"
                  className={`ghost-curse-option ${myPlayer.ghostCursePreference === 'NO_UPGRADE' ? 'is-active' : ''}`}
                  onClick={() => handleSelectGhostCurse('NO_UPGRADE')}
                >
                  <span>Ám khóa nâng cấp nhà (2 lượt)</span>
                  <small>Ngăn không cho xây nhà / khách sạn trên ô đất</small>
                </button>
              </div>
              <button
                type="button"
                className="ghost-roll-btn"
                disabled={!canRoll || rolling}
                onClick={rollDice}
              >
                <Ghost size={16} />
                {rolling ? 'Đang gieo...' : canRoll ? 'Gieo xúc xắc Bóng ma' : 'Chờ lượt Bóng ma'}
              </button>
              <p className="ghost-revive-hint">
                Đi qua đất kẻ thù để gieo lời nguyền. Tiêu 2 Oán hận để bẻ xúc xắc ±1 khi đối thủ tung!
              </p>
            </section>
          )}

          <section className="glass-card action-card-panel">
            <div className="card-title">
              <span>
                <Zap size={14} />
                Hành động
              </span>
              <b className="phase-badge">
                {isPlaying ? gameState.phase : gameState.roomStatus}
              </b>
            </div>

            {isWaiting && (
              <button
                type="button"
                className="primary wide start-side-btn"
                disabled={!canStartGame}
                onClick={startGame}
              >
                <Play size={16} />
                {startingGame ? 'Đang bắt đầu...' : 'Bắt đầu ván đấu'}
              </button>
            )}

            <button
              type="button"
              className="side-action roll-action"
              onClick={rollDice}
              disabled={!canRoll || rolling}
            >
              <div>
                <Dices size={20} />
              </div>
              <span>
                <strong>{isInJailTurn ? 'Thử gieo đôi ra tù' : 'Gieo xúc xắc'}</strong>
                <small>
                  {rolling
                    ? 'Đang gửi lệnh...'
                    : isInJailTurn
                      ? `Lượt tù ${myPlayer?.turnsInJail ?? 0}/3 — Gieo đôi để ra tù`
                      : canRoll
                        ? 'Nhấn để tung cặp xúc xắc'
                        : 'Chưa tới pha gieo xúc xắc'}
                </small>
              </span>
            </button>

            {canPayBail && (
              <button
                type="button"
                className="side-action bail-action"
                onClick={payBail}
              >
                <div>
                  <KeyRound size={20} />
                </div>
                <span>
                  <strong>Nộp bảo lãnh ({formatMoney(BAIL_AMOUNT)})</strong>
                  <small>Trả {formatMoney(BAIL_AMOUNT)} để ra tù ngay lập tức</small>
                </span>
              </button>
            )}

            <button
              type="button"
              className={`side-action buy-action ${canBuy ? 'enabled' : ''}`}
              disabled={!canBuy}
              onClick={buyProperty}
            >
              <div>
                <Landmark size={20} />
              </div>
              <span>
                <strong>
                  Mua bất động sản{isPurchasableTile && myTile?.price ? ` (${formatMoney(myTile.price)})` : ''}
                </strong>
                <small>
                  {canBuy
                    ? `Mua ${myTile?.name}`
                    : isMyTurn && gameState.phase === 'AWAITING_DECISION'
                      ? 'Ô hiện tại không thể mua hoặc không đủ tiền'
                      : 'Chưa thể mua ở giai đoạn này'}
                </small>
              </span>
            </button>

            {buyoutCandidateTile && (
              <button
                type="button"
                className={`side-action buyout-action ${canBuyout ? 'enabled' : ''}`}
                disabled={!canBuyout}
                onClick={buyoutProperty}
              >
                <div>
                  <Handshake size={20} />
                </div>
                <span>
                  <strong>Mua lại ô đất ({formatMoney(buyoutPrice)})</strong>
                  <small>
                    {canBuyout
                      ? `Mua đứt ${buyoutCandidateTile.name} (200% giá trị)`
                      : `Cần ${formatMoney(buyoutPrice)} để mua đứt ${buyoutCandidateTile.name}`}
                  </small>
                </span>
              </button>
            )}

            {isDebtSettlement && (
              <div className="debt-panel">
                <div className="debt-panel-head">
                  <span>Cần trả nợ</span>
                  <span>
                    Số dư: {formatMoney((myPlayer?.money ?? 0) - (myPlayer?.debt ?? 0))}
                  </span>
                </div>
                <div className="debt-sell-list">
                  {myOwnedTilesForSale.length === 0 ? (
                    <small>Không còn tài sản để bán.</small>
                  ) : (
                    myOwnedTilesForSale.map((tile) => {
                      const bCost = tile.buildingCost || 50000
                      const bVal =
                        tile.type === 'RAILROAD'
                          ? (tile.upgradeLevel ?? 0) * (tile.buildingCost || 100000)
                          : tile.hasHotel
                            ? 5 * bCost
                            : (tile.houseCount ?? 0) * bCost
                      const refund = Math.floor(((tile.price || 0) + bVal) / 2)
                      return (
                        <div className="debt-sell-row" key={tile.index}>
                          <span>
                            #{tile.index} {tile.name} (+{formatMoney(refund)})
                          </span>
                          <button
                            type="button"
                            className="debt-sell-btn"
                            onClick={() =>
                              socketRef.current?.sendSell(gameState.turnId, tile.index)
                            }
                          >
                            Bán
                          </button>
                        </div>
                      )
                    })
                  )}
                </div>
              </div>
            )}

            {canUpgrade && (
              <div className="upgrade-control-group">
                <button
                  type="button"
                  className="side-action upgrade-action enabled"
                  onClick={() => upgradeProperty()}
                >
                  <div>
                    <Building2 size={20} />
                  </div>
                  <span>
                    <strong>{upgradeTitleText}</strong>
                    <small>
                      {selectedUpgradeTile
                        ? `${selectedUpgradeTile.name} (${formatMoney(selectedUpgradeTile.buildingCost || 50000)})`
                        : 'Nâng cấp bất động sản'}
                    </small>
                  </span>
                </button>
              </div>
            )}

            <button
              type="button"
              className="end-turn"
              disabled={!canEndTurn}
              onClick={endTurn}
            >
              <ArrowRightCircle size={16} />
              Kết thúc lượt
            </button>
          </section>

          <section className="glass-card inventory-card">
            <div className="card-title">
              <span>
                <Backpack size={14} />
                Vật phẩm
              </span>
              <b>{myItems.length} / 5</b>
            </div>

            {myItems.length === 0 ? (
              <p className="muted-panel-text">Túi đồ trống</p>
            ) : (
              <div className="inventory-grid">
                {computedItems.map((ctrlItem, idx) => {
                  const rawItem = myItems[idx] || ctrlItem
                  const meta = ITEM_UI_META[ctrlItem.id] || { tone: 'rose' }
                  const isPassive = ctrlItem.id === 'RENT_SHIELD' || ctrlItem.triggerPhase === 'PASSIVE'
                  const usable = ctrlItem.usable
                  return (
                    <button
                      type="button"
                      className={`power-${meta.tone} ${isPassive ? 'is-passive-item' : ''}`}
                      disabled={!usable && !isPassive}
                      title={
                        isPassive
                          ? `${ctrlItem.name}: Tự động chắn tiền thuê`
                          : usable
                            ? `${ctrlItem.name}: ${ctrlItem.description || ''}`
                            : `${ctrlItem.name}: ${ctrlItem.reason || 'Chưa thể sử dụng'}`
                      }
                      onClick={() => openOrUseItem(rawItem)}
                      key={`${ctrlItem.id}-${idx}`}
                    >
                      <ItemIcon itemId={ctrlItem.id} />
                      <span>{ctrlItem.name}</span>
                      {isPassive && (
                        <small className="item-passive-badge">Tự động chắn tiền thuê</small>
                      )}
                    </button>
                  )
                })}
              </div>
            )}

            {pendingItem && (
              <form className="item-context-box" onSubmit={submitPendingItem}>
                <p>
                  Dùng <b>{pendingItem.name}</b>
                </p>
                {ITEM_UI_META[pendingItem.id]?.contextType === 'desiredDiceValue' && (
                  <label>
                    Chọn tổng xúc xắc (2–12):
                    <input
                      type="number"
                      min={2}
                      max={12}
                      value={desiredDiceValue}
                      onChange={(e) => setDesiredDiceValue(e.target.value)}
                    />
                  </label>
                )}
                {ITEM_UI_META[pendingItem.id]?.contextType === 'targetPlayerId' && (
                  <label>
                    Chọn đối thủ:
                    <select
                      value={targetPlayerId}
                      onChange={(e) => setTargetPlayerId(e.target.value)}
                    >
                      {activeOpponents.map((opp) => (
                        <option value={opp.id} key={opp.id}>
                          {opp.name}
                        </option>
                      ))}
                    </select>
                  </label>
                )}
                {ITEM_UI_META[pendingItem.id]?.contextType === 'targetTileIndex' && (
                  <label>
                    Chọn ô đất mục tiêu:
                    <select
                      value={targetTileIndex}
                      onChange={(e) => setTargetTileIndex(e.target.value)}
                    >
                      {targetableTiles.map((tile) => (
                        <option value={tile.index} key={tile.index}>
                          #{tile.index} {tile.name} ({formatMoney(tile.price)})
                        </option>
                      ))}
                    </select>
                  </label>
                )}
                <div className="item-context-actions">
                  <button type="submit" className="confirm-item-btn">
                    Kích hoạt
                  </button>
                  <button
                    type="button"
                    className="cancel-item-btn"
                    onClick={() => setPendingItem(null)}
                  >
                    Hủy
                  </button>
                </div>
              </form>
            )}
          </section>
        </aside>
      </div>

      {surrenderModal && (
        <div className="modal-backdrop" role="dialog" aria-modal="true" aria-label="Xác nhận đầu hàng">
          <div className="confirm-modal">
            <p className="eyebrow">Hành động không thể hoàn tác</p>
            <h2>Xác nhận đầu hàng?</h2>
            <p>
              Bạn sẽ tuyên bố phá sản hoàn toàn, chuyển giao tài sản còn lại và rời khỏi trận đấu
              này ngay lập tức.
            </p>
            <div className="confirm-modal-actions">
              <button
                type="button"
                className="confirm-secondary"
                disabled={surrendering}
                onClick={() => setSurrenderModal(false)}
              >
                Hủy
              </button>
              <button
                type="button"
                className="confirm-danger"
                disabled={surrendering}
                onClick={confirmSurrender}
              >
                {surrendering ? 'Đang xử lý...' : 'Xác nhận đầu hàng'}
              </button>
            </div>
          </div>
        </div>
      )}

      <SessionGuardModal
        open={tabGuard.tabConflict}
        takingOver={tabGuard.takingOver}
        errorMsg={tabGuard.takeoverError}
        onConfirm={tabGuard.confirmTakeover}
        onCancel={tabGuard.cancelTakeover}
      />

      {toast && (
        <div className="game-toast" role="status">
          {toast}
        </div>
      )}
    </main>
  )
}
