import { useCallback, useEffect, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import {
  Plus,
  KeyRound,
  Users,
  Crown,
  MapPin,
  Gamepad2,
  RefreshCw,
  AlertCircle,
  DoorOpen,
  Lock,
  Infinity as InfinityIcon,
  Download,
  FileText,
  Eye,
  EyeOff,
  Play,
} from 'lucide-react'
import Topbar from '../../components/Topbar'
import Logo from '../../components/Logo'
import CreateRoomModal from '../../components/CreateRoomModal'
import SessionGuardModal from '../../components/SessionGuardModal'
import api, { getApiError, parseGamePayload } from '../../plugins/api'
import { exportMatchLog, listCachedMatches } from '../../plugins/matchLogCache'
import { performLogout } from '../../plugins/sessionGuard'
import { useSingleTabGuard } from '../../plugins/useSingleTabGuard'

function readStoredUser() {
  try {
    return JSON.parse(localStorage.getItem('currentUser') || '{}')
  } catch {
    return {}
  }
}

function normalizeRoom(room) {
  const statusCode = room.status || 'WAITING'
  const statusLabel =
    statusCode === 'PLAYING'
      ? 'Đang chơi'
      : statusCode === 'FINISHED'
        ? 'Đã kết thúc'
        : 'Đang chờ'
  return {
    id: room.roomId || room.id,
    hostId: room.hostId || '',
    host: room.hostName || room.hostId || 'Chủ phòng',
    roomName: room.roomName || 'Phòng Monopoly',
    players: Number(room.currentPlayers ?? room.players ?? 0),
    maxPlayers: Number(room.maxPlayers ?? 4),
    hasPassword: Boolean(room.hasPassword),
    endlessMode: Boolean(room.endlessMode),
    botCount: Number(room.botCount ?? 0),
    statusCode,
    statusLabel,
  }
}

export default function HomePage() {
  const navigate = useNavigate()
  const [createModal, setCreateModal] = useState(false)
  const [creatingRoom, setCreatingRoom] = useState(false)
  const [createError, setCreateError] = useState('')
  const [roomCode, setRoomCode] = useState('')
  const [activeTab, setActiveTab] = useState('Tất cả')
  const [rooms, setRooms] = useState([])
  const [loadingRooms, setLoadingRooms] = useState(true)
  const [joiningId, setJoiningId] = useState('')
  const [lobbyError, setLobbyError] = useState('')
  const [currentUser, setCurrentUser] = useState(readStoredUser)
  const [activeRoom, setActiveRoom] = useState(null)
  const [loggingOutRejoin, setLoggingOutRejoin] = useState(false)
  const [passwordModal, setPasswordModal] = useState({
    open: false,
    roomId: '',
    roomName: '',
    password: '',
    showPassword: false,
    error: '',
  })
  const [cachedMatches, setCachedMatches] = useState(() => listCachedMatches())

  const tabGuard = useSingleTabGuard({
    userId: currentUser.userId || currentUser.id || currentUser.username || '',
  })

  const normalizeActiveRoom = useCallback((candidate) => {
    if (!candidate || typeof candidate !== 'object' || !candidate.roomId) return null
    if (candidate.status === 'FINISHED' || candidate.playerStatus === 'BANKRUPT') return null
    return {
      roomId: candidate.roomId,
      roomName: candidate.roomName || 'Phòng Monopoly',
      status: candidate.status || 'PLAYING',
      playerStatus: candidate.playerStatus || 'ACTIVE',
    }
  }, [])

  const fetchActiveRoom = useCallback(async () => {
    try {
      const response = await api.get('/api/v1/rooms/active')
      const payload = parseGamePayload(response.data)
      const normalized = normalizeActiveRoom(payload?.activeRoom ?? payload)
      setActiveRoom(normalized)
      if (normalized?.roomId) {
        sessionStorage.setItem('activeRoomId', normalized.roomId)
      } else {
        sessionStorage.removeItem('activeRoomId')
      }
    } catch {
      // Fallback handled by /auth/me or polling
    }
  }, [normalizeActiveRoom])

  const fetchRooms = useCallback(async () => {
    try {
      const response = await api.get('/api/v1/rooms')
      const payload = parseGamePayload(response.data)
      if (Array.isArray(payload)) {
        setRooms(payload.map(normalizeRoom))
      } else {
        setRooms([])
      }
      setLobbyError('')
    } catch (error) {
      if (error.response?.status === 401) {
        navigate('/login', { replace: true })
        return
      }
      setLobbyError(getApiError(error, 'Không thể tải danh sách phòng.'))
    } finally {
      setLoadingRooms(false)
    }
  }, [navigate])

  const fetchProfile = useCallback(async () => {
    try {
      const response = await api.get('/api/v1/auth/me')
      const payload = parseGamePayload(response.data)
      if (payload && (payload.userId || payload.username)) {
        setCurrentUser(payload)
        localStorage.setItem('currentUser', JSON.stringify(payload))
        if ('activeRoom' in payload) {
          const normalized = normalizeActiveRoom(payload.activeRoom)
          setActiveRoom(normalized)
          if (normalized?.roomId) {
            sessionStorage.setItem('activeRoomId', normalized.roomId)
          } else {
            sessionStorage.removeItem('activeRoomId')
          }
        }
      }
    } catch (error) {
      if (error.response?.status === 401) {
        navigate('/login', { replace: true })
      }
    }
  }, [navigate, normalizeActiveRoom])

  useEffect(() => {
    const token = localStorage.getItem('accessToken')
    if (!token) {
      navigate('/login', { replace: true })
      return undefined
    }
    let cancelled = false
    Promise.resolve().then(() => {
      if (cancelled) return
      void fetchProfile()
      void fetchActiveRoom()
      void fetchRooms()
    })
    const timer = window.setInterval(() => {
      if (!cancelled) {
        void fetchRooms()
        void fetchActiveRoom()
        setCachedMatches(listCachedMatches())
      }
    }, 5000)
    return () => {
      cancelled = true
      window.clearInterval(timer)
    }
  }, [navigate, fetchProfile, fetchActiveRoom, fetchRooms])

  const openGameRoom = (roomId, turnId = 1) => {
    sessionStorage.setItem('activeRoomId', roomId)
    navigate(`/game?roomId=${encodeURIComponent(roomId)}`, {
      state: { roomId, turnId },
    })
  }

  const createRoom = async ({ roomName, maxPlayers, password = '' }) => {
    if (activeRoom?.roomId) {
      setCreateModal(false)
      setLobbyError('Bạn đang thuộc một phòng khác. Vui lòng quay lại phòng hiện tại.')
      return
    }
    setLobbyError('')
    setCreateError('')
    setCreatingRoom(true)
    try {
      const body = { roomName, maxPlayers }
      if (password && password.trim()) {
        body.password = password.trim()
      }
      const response = await api.post('/api/v1/rooms', body)
      if (response.data?.type === 'ERROR') {
        const errPayload = parseGamePayload(response.data)
        const errCode = errPayload.error || errPayload.code || ''
        if (errCode === 'ALREADY_IN_ANOTHER_ROOM' && errPayload.activeRoomId) {
          setActiveRoom({
            roomId: errPayload.activeRoomId,
            roomName: errPayload.activeRoomName || 'Phòng hiện tại',
            status: 'PLAYING',
            playerStatus: 'ACTIVE',
          })
          setCreateModal(false)
        }
        const msg = errPayload.message || errPayload.error || 'Không thể tạo phòng.'
        setCreateError(msg)
        setLobbyError(msg)
        return
      }
      const payload = parseGamePayload(response.data)
      if (!payload?.roomId) {
        const msg = 'Máy chủ không trả về mã phòng.'
        setCreateError(msg)
        setLobbyError(msg)
        return
      }
      setCreateModal(false)
      openGameRoom(payload.roomId, payload.turnId ?? 1)
    } catch (error) {
      if (error.response?.status === 401) {
        navigate('/login', { replace: true })
        return
      }
      const errData = parseGamePayload(error.response?.data)
      const errCode = errData?.error || errData?.code || ''
      if (errCode === 'ALREADY_IN_ANOTHER_ROOM' && errData?.activeRoomId) {
        setActiveRoom({
          roomId: errData.activeRoomId,
          roomName: errData.activeRoomName || 'Phòng hiện tại',
          status: 'PLAYING',
          playerStatus: 'ACTIVE',
        })
        setCreateModal(false)
      }
      const msg = getApiError(error, 'Không thể tạo phòng.')
      setCreateError(msg)
      setLobbyError(msg)
    } finally {
      setCreatingRoom(false)
    }
  }

  const joinRoom = async (rawRoomId, passwordOverride = null) => {
    const cleanId = rawRoomId.trim()
    if (!cleanId) {
      setLobbyError('Vui lòng nhập mã phòng hợp lệ.')
      return
    }
    if (activeRoom?.roomId && activeRoom.roomId !== cleanId) {
      setLobbyError('Bạn đang ở trong một phòng khác. Vui lòng quay lại phòng hiện tại.')
      return
    }
    const targetRoom = rooms.find((r) => r.id === cleanId)
    const isAlreadyHost = rooms.some(
      (r) => r.id === cleanId && currentUser.userId && r.hostId === currentUser.userId,
    )
    const isAlreadyActive = (activeRoom?.roomId || activeRoomId) === cleanId
    if (
      passwordOverride === null &&
      targetRoom?.hasPassword &&
      !isAlreadyHost &&
      !isAlreadyActive
    ) {
      setPasswordModal({
        open: true,
        roomId: cleanId,
        roomName: targetRoom.roomName || cleanId,
        password: '',
        showPassword: false,
        error: '',
      })
      return
    }
    const canReenterDirectly = (code, msg) =>
      code === 'ALREADY_IN_ROOM' ||
      /ALREADY_IN_ROOM/i.test(msg) ||
      ((code === 'ROOM_NOT_WAITING' || /ROOM_NOT_WAITING/i.test(msg)) &&
        (isAlreadyHost || isAlreadyActive))

    setLobbyError('')
    setJoiningId(cleanId)
    try {
      const joinBody = {
        userName: currentUser.displayName || currentUser.username,
      }
      if (passwordOverride !== null && passwordOverride.trim() !== '') {
        joinBody.password = passwordOverride.trim()
      }
      const response = await api.post(
        `/api/v1/rooms/${encodeURIComponent(cleanId)}/join`,
        joinBody,
      )
      if (response.data?.type === 'ERROR') {
        const errPayload = parseGamePayload(response.data)
        const errCode = errPayload.error || errPayload.code || response.data?.code || ''
        const errMsg = errPayload.message || errPayload.error || 'Không thể tham gia phòng.'
        if (errCode === 'ALREADY_IN_ANOTHER_ROOM' && errPayload.activeRoomId) {
          setActiveRoom({
            roomId: errPayload.activeRoomId,
            roomName: errPayload.activeRoomName || 'Phòng hiện tại',
            status: 'PLAYING',
            playerStatus: 'ACTIVE',
          })
          setPasswordModal((prev) => ({ ...prev, open: false }))
          setLobbyError(errMsg)
          return
        }
        if (canReenterDirectly(errCode, errMsg)) {
          setPasswordModal((prev) => ({ ...prev, open: false }))
          openGameRoom(cleanId)
          return
        }
        if (errCode === 'INVALID_ROOM_PASSWORD' || /INVALID_ROOM_PASSWORD/i.test(errMsg)) {
          setPasswordModal((prev) => ({
            open: true,
            roomId: cleanId,
            roomName: targetRoom?.roomName || prev.roomName || cleanId,
            password: prev.open && prev.roomId === cleanId ? prev.password : '',
            showPassword: prev.open && prev.roomId === cleanId ? prev.showPassword : false,
            error:
              passwordOverride !== null
                ? errMsg || 'Mật khẩu phòng không chính xác.'
                : 'Phòng này yêu cầu mật khẩu để tham gia.',
          }))
          return
        }
        setLobbyError(errMsg)
        return
      }
      const payload = parseGamePayload(response.data)
      const targetRoomId = payload.roomId || cleanId
      setPasswordModal((prev) => ({ ...prev, open: false, password: '', error: '' }))
      openGameRoom(targetRoomId, payload.turnId ?? 1)
    } catch (error) {
      if (error.response?.status === 401) {
        navigate('/login', { replace: true })
        return
      }
      const errData = parseGamePayload(error.response?.data)
      const errCode = errData?.error || errData?.code || error.response?.data?.code || ''
      const errMsg = String(errData?.message || errData?.error || '')
      if (errCode === 'ALREADY_IN_ANOTHER_ROOM' || errData?.activeRoomId) {
        setActiveRoom({
          roomId: errData.activeRoomId || activeRoom?.roomId || '',
          roomName: errData.activeRoomName || 'Phòng hiện tại',
          status: 'PLAYING',
          playerStatus: 'ACTIVE',
        })
        setPasswordModal((prev) => ({ ...prev, open: false }))
        setLobbyError(errMsg || 'Bạn đang tham gia một phòng khác.')
        return
      }
      if (canReenterDirectly(errCode, errMsg)) {
        setPasswordModal((prev) => ({ ...prev, open: false }))
        openGameRoom(cleanId)
        return
      }
      if (errCode === 'INVALID_ROOM_PASSWORD' || /INVALID_ROOM_PASSWORD/i.test(errMsg)) {
        setPasswordModal((prev) => ({
          open: true,
          roomId: cleanId,
          roomName: targetRoom?.roomName || prev.roomName || cleanId,
          password: prev.open && prev.roomId === cleanId ? prev.password : '',
          showPassword: prev.open && prev.roomId === cleanId ? prev.showPassword : false,
          error:
            passwordOverride !== null
              ? errMsg || 'Mật khẩu phòng không chính xác.'
              : 'Phòng này yêu cầu mật khẩu để tham gia.',
        }))
        return
      }
      setLobbyError(getApiError(error, 'Không thể tham gia phòng.'))
    } finally {
      setJoiningId('')
    }
  }

  const handleSubmitPasswordModal = (event) => {
    event.preventDefault()
    if (!passwordModal.roomId) return
    if (!passwordModal.password.trim()) {
      setPasswordModal((prev) => ({ ...prev, error: 'Vui lòng nhập mật khẩu phòng.' }))
      return
    }
    void joinRoom(passwordModal.roomId, passwordModal.password)
  }

  const handleJoinByCode = (event) => {
    event.preventDefault()
    joinRoom(roomCode)
  }

  const handleRejoinLogout = async () => {
    if (loggingOutRejoin) return
    setLoggingOutRejoin(true)
    await performLogout()
    navigate('/login', { replace: true })
  }

  const openRooms = rooms.filter((room) => room.statusCode !== 'FINISHED')
  const filteredRooms = openRooms.filter((room) => {
    if (activeTab === 'Đang chờ') return room.statusCode === 'WAITING'
    if (activeTab === 'Đang chơi') return room.statusCode === 'PLAYING'
    return true
  })

  const displayName = currentUser.displayName || currentUser.username || 'Người chơi'
  const usernameHandle = currentUser.username ? `@${currentUser.username}` : 'Đang đồng bộ...'
  const ratingPoints = currentUser.ratingPoints ?? 1000
  const avatarInitial = displayName.charAt(0).toUpperCase()
  const activeRoomId = activeRoom?.roomId || sessionStorage.getItem('activeRoomId')
  const hasActiveRoom = Boolean(activeRoom?.roomId)

  return (
    <main className="lobby app-shell lobby-redesign">
      <Topbar user={currentUser} />
      <div className="lobby-layout lobby-layout-new">
        <aside className="profile-card lobby-profile">
          <div className="profile-cover">
            <Logo small />
          </div>
          <div className="profile-main">
            <div className="avatar large">{avatarInitial}</div>
            <div>
              <h2>{displayName}</h2>
              <p>{usernameHandle}</p>
            </div>
          </div>
          <div className="stats">
            <div>
              <span>ELO</span>
              <b>{Number(ratingPoints).toLocaleString()}</b>
            </div>
            <div>
              <span>TRẠNG THÁI</span>
              <b>Online</b>
            </div>
            <div>
              <span>PHÒNG MỞ</span>
              <b>{openRooms.length}</b>
            </div>
          </div>
        </aside>

        <section className="rooms-section">
          <div className="page-heading">
            <div>
              <p className="eyebrow">Sảnh chính</p>
              <h1>Chọn phòng chơi</h1>
            </div>
            <div className="heading-tools">
              <div className="quick-heading">
                <span>
                  <span className="online-dot" />
                  {openRooms.length} phòng đang mở
                </span>
              </div>
              <button
                type="button"
                className="refresh-button"
                onClick={() => navigate('/replay')}
              >
                <Play size={14} />
                Replay Log
              </button>
              <button
                type="button"
                className="refresh-button"
                onClick={fetchRooms}
                disabled={loadingRooms}
              >
                <RefreshCw size={14} className={loadingRooms ? 'spin' : ''} />
                Làm mới
              </button>
            </div>
          </div>

          {lobbyError && (
            <div className="lobby-error-banner" role="alert">
              <AlertCircle size={15} />
              <span>{lobbyError}</span>
            </div>
          )}

          {activeRoomId && (
            <div className="resume-room-banner">
              <span>Bạn đang có phiên chơi tại phòng <b>{activeRoomId}</b></span>
              <button type="button" onClick={() => openGameRoom(activeRoomId)}>
                Quay lại phòng
              </button>
            </div>
          )}

          <div className="quick-actions">
            <button
              type="button"
              className="create-room-hero"
              disabled={hasActiveRoom}
              onClick={() => {
                setCreateError('')
                setCreateModal(true)
              }}
            >
              <div className="quick-icon">
                <Plus size={21} />
              </div>
              <div>
                <small>Tạo ván mới</small>
                <strong>Tạo phòng mới</strong>
                <span>
                  <Crown size={13} /> Party Mode · Server Authoritative
                </span>
              </div>
              <Gamepad2 className="quick-decor" size={38} />
            </button>

            <form className="join-room-card" onSubmit={handleJoinByCode}>
              <div className="join-title">
                <KeyRound size={16} />
                <span>Tham gia bằng mã</span>
              </div>
              <div className="join-input-row">
                <input
                  value={roomCode}
                  onChange={(event) => setRoomCode(event.target.value)}
                  placeholder="room-xxxxxxxx"
                  aria-label="Mã phòng"
                  disabled={hasActiveRoom}
                />
                <button
                  type="submit"
                  disabled={hasActiveRoom || !roomCode.trim() || Boolean(joiningId)}
                >
                  {joiningId ? 'Đang vào...' : 'Vào phòng'}
                </button>
              </div>
            </form>
          </div>

          <div className="room-toolbar">
            <div className="tabs">
              {['Tất cả', 'Đang chờ', 'Đang chơi'].map((tab) => (
                <button
                  type="button"
                  className={activeTab === tab ? 'active' : ''}
                  onClick={() => setActiveTab(tab)}
                  key={tab}
                >
                  {tab}
                </button>
              ))}
            </div>
            <span className="filter">Tự động cập nhật mỗi 5s</span>
          </div>

          {loadingRooms && rooms.length === 0 ? (
            <div className="empty-rooms-card">
              <RefreshCw size={24} className="spin" />
              <h3>Đang tải danh sách phòng...</h3>
            </div>
          ) : filteredRooms.length === 0 ? (
            <div className="empty-rooms-card">
              <DoorOpen size={28} />
              <h3>Chưa có phòng nào đang mở</h3>
              <p>Hãy nhấn &quot;Tạo phòng mới&quot; để khởi tạo bàn đấu và mời bạn bè tham gia.</p>
            </div>
          ) : (
            <div className="room-grid">
              {filteredRooms.map((room, index) => {
                const isFull = room.players >= room.maxPlayers
                const isWaiting = room.statusCode === 'WAITING'
                const isHostSelf = Boolean(currentUser.userId) && room.hostId === currentUser.userId
                const isSelfInRoom = isHostSelf || activeRoomId === room.id
                return (
                  <article className="room-card" key={room.id}>
                    <div className={`room-cover room-cover-${index % 3}`}>
                      <div className="room-cover-icon">
                        <MapPin size={22} />
                      </div>
                      <span className={room.statusCode === 'PLAYING' ? 'playing' : ''}>
                        {room.statusLabel}
                      </span>
                    </div>
                    <div className="room-card-body">
                      <div className="room-card-top">
                        <div>
                          <small>Mã phòng</small>
                          <h3>{room.id}</h3>
                        </div>
                        <div className="room-badges-group">
                          {room.hasPassword && (
                            <span className="mode-badge mode-badge-lock" title="Phòng có mật khẩu">
                              <Lock size={11} />
                              Có mật khẩu
                            </span>
                          )}
                          {room.endlessMode && (
                            <span className="mode-badge mode-badge-endless" title="Chế độ Vô tận">
                              <InfinityIcon size={11} />
                              Endless
                            </span>
                          )}
                          {!room.hasPassword && !room.endlessMode && (
                            <span className="mode-badge">Party</span>
                          )}
                        </div>
                      </div>
                      <p className="room-map">
                        <MapPin size={13} />
                        {room.roomName}
                      </p>
                      <p className="room-host">
                        Chủ phòng: <b>{room.host}{isHostSelf ? ' (Bạn)' : ''}</b>
                      </p>
                      <div className="seat-progress">
                        <div>
                          <Users size={14} />
                          <span>
                            <b>{room.players}</b>/{room.maxPlayers} người
                          </span>
                        </div>
                        <div className="seat-bar">
                          <i style={{ width: `${Math.min(100, (room.players / room.maxPlayers) * 100)}%` }} />
                        </div>
                      </div>
                      <button
                        type="button"
                        className="join-btn room-card-button"
                        disabled={
                          hasActiveRoom
                            ? room.id !== activeRoom.roomId
                            : !isSelfInRoom && (isFull || !isWaiting || joiningId === room.id)
                        }
                        onClick={() => (isSelfInRoom ? openGameRoom(room.id) : joinRoom(room.id))}
                      >
                        {joiningId === room.id
                          ? 'Đang vào...'
                          : isSelfInRoom
                            ? 'Vào lại phòng'
                            : !isWaiting
                              ? room.statusLabel
                              : isFull
                                ? 'Đã đầy'
                                : 'Vào phòng'}
                      </button>
                    </div>
                  </article>
                )
              })}
            </div>
          )}

          {cachedMatches.length > 0 && (
            <section className="recent-logs-card" aria-label="Nhật ký ván gần đây">
              <div className="recent-logs-head">
                <div>
                  <FileText size={15} />
                  <strong>Nhật ký ván gần đây</strong>
                </div>
                <small>Tự động xóa sau 3 ván hoặc 30 phút</small>
              </div>
              <div className="recent-logs-list">
                {cachedMatches.map((entry) => (
                  <div className="recent-log-item" key={entry.roomId}>
                    <div className="recent-log-meta">
                      <strong>{entry.roomName || entry.roomId}</strong>
                      <span>
                        {entry.roomId} • {entry.finished ? 'Đã kết thúc' : 'Đang lưu tạm'} • Lượt{' '}
                        {entry.turnId || 0}
                      </span>
                    </div>
                    <button
                      type="button"
                      className="recent-log-export-btn"
                      onClick={() => {
                        void exportMatchLog(entry.roomId).then(() => {
                          setCachedMatches(listCachedMatches())
                        })
                      }}
                    >
                      <Download size={13} />
                      Xuất .txt
                    </button>
                  </div>
                ))}
              </div>
            </section>
          )}
        </section>
      </div>

      {passwordModal.open && (
        <div
          className="modal-backdrop"
          onClick={() => setPasswordModal((prev) => ({ ...prev, open: false, error: '' }))}
        >
          <form
            className="create-modal"
            onClick={(event) => event.stopPropagation()}
            onSubmit={handleSubmitPasswordModal}
          >
            <button
              type="button"
              className="modal-close"
              onClick={() => setPasswordModal((prev) => ({ ...prev, open: false, error: '' }))}
              aria-label="Đóng"
            >
              ×
            </button>
            <p className="eyebrow">Phòng riêng tư</p>
            <h2>Nhập mật khẩu phòng</h2>
            <p className="modal-sub-copy">
              Phòng <strong>{passwordModal.roomName}</strong> ({passwordModal.roomId}) yêu cầu mật
              khẩu để tham gia.
            </p>
            {passwordModal.error && <div className="modal-error">{passwordModal.error}</div>}
            <label>
              Mật khẩu
              <div className="password-input-wrap">
                <input
                  type={passwordModal.showPassword ? 'text' : 'password'}
                  value={passwordModal.password}
                  onChange={(event) =>
                    setPasswordModal((prev) => ({
                      ...prev,
                      password: event.target.value,
                      error: '',
                    }))
                  }
                  placeholder="Nhập mật khẩu phòng"
                  autoFocus
                />
                <button
                  type="button"
                  className="password-toggle-btn"
                  onClick={() =>
                    setPasswordModal((prev) => ({ ...prev, showPassword: !prev.showPassword }))
                  }
                  aria-label={passwordModal.showPassword ? 'Ẩn mật khẩu' : 'Hiện mật khẩu'}
                >
                  {passwordModal.showPassword ? <EyeOff size={16} /> : <Eye size={16} />}
                </button>
              </div>
            </label>
            <button
              type="submit"
              className="primary wide"
              disabled={Boolean(joiningId)}
            >
              {joiningId ? 'Đang kiểm tra...' : 'Xác nhận vào phòng'}
            </button>
          </form>
        </div>
      )}

      {createModal && !hasActiveRoom && (
        <CreateRoomModal
          open={createModal}
          onClose={() => setCreateModal(false)}
          onCreate={createRoom}
          loading={creatingRoom}
          serverError={createError}
        />
      )}

      {hasActiveRoom && (
        <div className="modal-backdrop" role="dialog" aria-modal="true" aria-label="Quay lại phòng đang chơi">
          <div className="confirm-modal rejoin-modal">
            <p className="eyebrow">Phiên chơi đang diễn ra</p>
            <h2>Bạn có muốn quay lại phòng không</h2>
            <p>
              Tài khoản của bạn hiện đang tham gia một trận đấu chưa kết thúc. Vui lòng vào lại
              phòng hoặc đăng xuất tài khoản.
            </p>
            <div className="confirm-modal-meta">
              <span>
                Phòng: <strong>{activeRoom.roomName}</strong>
              </span>
              <span>
                Mã phòng: <strong>{activeRoom.roomId}</strong>
              </span>
            </div>
            <div className="confirm-modal-actions">
              <button
                type="button"
                className="confirm-danger"
                disabled={loggingOutRejoin}
                onClick={handleRejoinLogout}
              >
                {loggingOutRejoin ? 'Đang đăng xuất...' : 'Đăng Xuất'}
              </button>
              <button
                type="button"
                className="confirm-primary"
                disabled={loggingOutRejoin}
                onClick={() => openGameRoom(activeRoom.roomId)}
              >
                Vào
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
    </main>
  )
}
