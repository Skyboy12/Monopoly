import { useEffect, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { Plus, KeyRound, Users, Crown, MapPin, Gamepad2 } from 'lucide-react'
import Topbar from '../../components/Topbar'
import Logo from '../../components/Logo'
import CreateRoomModal from '../../components/CreateRoomModal'
import api, { getApiError, parseGamePayload } from '../../plugins/api'

export default function HomePage() {
  const navigate = useNavigate()
  const [createModal, setCreateModal] = useState(false)
  const [roomCode, setRoomCode] = useState('')
  const [rooms, setRooms] = useState([])
  const [lobbyError, setLobbyError] = useState('')
  const currentUser = (() => {
    try {
      return JSON.parse(localStorage.getItem('currentUser') || '{}')
    } catch {
      return {}
    }
  })()

  const normalizeRoom = (room) => ({
    id: room.roomId || room.id,
    host: room.hostName || room.hostId || 'Không rõ',
    map: room.roomName || 'Phòng chơi',
    players: Number(room.currentPlayers ?? room.players ?? 0),
    maxPlayers: Number(room.maxPlayers ?? 4),
    mode: room.mode || 'Monopoly',
    status: room.status === 'PLAYING' ? 'Đang chơi' : room.status === 'FINISHED' ? 'Đã kết thúc' : 'Đang chờ',
  })

  useEffect(() => {
    api.get('/api/v1/rooms')
      .then((response) => {
        const payload = parseGamePayload(response.data)
        setRooms(Array.isArray(payload) ? payload.map(normalizeRoom) : [])
      })
      .catch((error) => setLobbyError(getApiError(error, 'Không thể tải danh sách phòng.')))
  }, [])

  const createRoom = async ({ roomName, maxPlayers }) => {
    setLobbyError('')
    try {
      const response = await api.post('/api/v1/rooms', { roomName, maxPlayers })
      const payload = parseGamePayload(response.data)
      navigate(`/game?roomId=${encodeURIComponent(payload.roomId)}`, { state: { roomId: payload.roomId, turnId: payload.turnId || 0 } })
    } catch (error) {
      setLobbyError(getApiError(error, 'Không thể tạo phòng.'))
    } finally {
      setCreateModal(false)
    }
  }

  const joinRoom = async (roomId) => {
    setLobbyError('')
    try {
      const response = await api.post(`/api/v1/rooms/${encodeURIComponent(roomId)}/join`, { userName: currentUser.displayName || currentUser.username })
      const payload = parseGamePayload(response.data)
      const joinedRoomId = payload.roomId || roomId
      navigate(`/game?roomId=${encodeURIComponent(joinedRoomId)}`, { state: { roomId: joinedRoomId, turnId: payload.turnId || 0 } })
    } catch (error) {
      setLobbyError(getApiError(error, 'Không thể tham gia phòng.'))
    }
  }

  const filteredRooms = rooms

  return (
    <main className="lobby app-shell lobby-redesign">
      <Topbar onLogout={() => navigate('/login')} />
      <div className="lobby-layout lobby-layout-new">
        <aside className="profile-card lobby-profile">
          <div className="profile-cover"><Logo small /></div>
          <div className="profile-main"><div className="avatar large">{(currentUser.displayName || currentUser.username || '?').charAt(0).toUpperCase()}</div><div><h2>{currentUser.displayName || currentUser.username || 'Người chơi'}</h2><p>{currentUser.username || ''}</p></div></div>
        </aside>
        <section className="rooms-section">
          <div className="page-heading"><div><p className="eyebrow">Sảnh chính</p><h1>Chọn phòng chơi</h1></div><div className="quick-heading"><span><span className="online-dot"/>{rooms.filter((room) => room.status === 'Đang chờ' && room.players < room.maxPlayers).length} phòng đang mở</span></div></div>
          <div className="quick-actions">
            <button className="create-room-hero" onClick={() => setCreateModal(true)}><div className="quick-icon"><Plus size={21}/></div><div><small>Tạo ván mới</small><strong>Tạo phòng mới</strong><span><Crown size={13}/> Tùy chỉnh trong phòng</span></div><Gamepad2 className="quick-decor" size={38}/></button>
            <div className="join-room-card"><div className="join-title"><KeyRound size={16}/><span>Tham gia bằng mã</span></div><div className="join-input-row"><input value={roomCode} onChange={(event) => setRoomCode(event.target.value.toUpperCase())} placeholder="MNP-2408"/><button onClick={() => roomCode && joinRoom(roomCode)}>Vào phòng</button></div></div>
          </div>
          <div className="room-toolbar"><div className="tabs"><button className="active">Tất cả</button></div><button className="filter">≡ Bộ lọc</button></div>
          <div className="room-grid">
            {filteredRooms.map((room, index) => (
              <article className="room-card" key={room.id}>
                <div className={`room-cover room-cover-${index}`}><div className="room-cover-icon"><MapPin size={22}/></div><span className={room.status === 'Đang chơi' ? 'playing' : ''}>{room.status}</span></div>
                <div className="room-card-body">
                  <div className="room-card-top"><div><small>Mã phòng</small><h3>{room.id}</h3></div><span className="mode-badge">{room.mode}</span></div>
                  <p className="room-map"><MapPin size={13}/>{room.map}</p>
                  <p className="room-host">Chủ phòng: <b>{room.host}</b></p>
                  <div className="seat-progress"><div><Users size={14}/><span><b>{room.players}</b>/{room.maxPlayers} người</span></div><div className="seat-bar"><i style={{width:`${room.players/room.maxPlayers*100}%`}}/></div></div>
                  <button className="join-btn room-card-button" disabled={room.players >= room.maxPlayers || room.status !== 'Đang chờ'} onClick={() => joinRoom(room.id)}>{room.status !== 'Đang chờ' ? room.status : 'Vào phòng'}</button>
                </div>
              </article>
            ))}
            {filteredRooms.length === 0 && <p className="lobby-error">{lobbyError || 'Hiện chưa có phòng phù hợp.'}</p>}
          </div>
        </section>
      </div>
          {lobbyError && <div className="lobby-error">{lobbyError}</div>}
      <CreateRoomModal open={createModal} onClose={() => setCreateModal(false)} onCreate={createRoom} />
    </main>
  )
}
