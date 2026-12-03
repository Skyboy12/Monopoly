import { useCallback, useEffect, useRef, useState } from 'react'
import { useLocation, useNavigate, useSearchParams } from 'react-router-dom'
import { Dices, MapPin, Volume2, LogOut, Sparkles, Timer, Users, ScrollText, Home, Zap, Landmark, ArrowRightCircle, Backpack, Magnet, ShieldCheck, Rocket, Trophy, BookOpen, Gamepad2 } from 'lucide-react'
import Board from '../../components/Board'
import api, { getApiError, parseGamePayload } from '../../plugins/api'
import { createGameSocket } from '../../plugins/gameSocket'

export default function GameRoomPage() {
  const navigate = useNavigate()
  const location = useLocation()
  const [searchParams] = useSearchParams()
  const roomId = location.state?.roomId || searchParams.get('roomId') || ''
  const [currentUser] = useState(() => {
    try {
      return JSON.parse(localStorage.getItem('currentUser') || '{}')
    } catch {
      return {}
    }
  })
  const playerId = currentUser.userId || currentUser.id || ''
  const [gameState, setGameState] = useState(null)
  const [rolled, setRolled] = useState(false)
  const [turnTime, setTurnTime] = useState(0)
  const [rolling, setRolling] = useState(false)
  const [toast, setToast] = useState('')
  const [turnId, setTurnId] = useState(location.state?.turnId || 0)
  const socketRef = useRef(null)

  const applySnapshot = useCallback((snapshot) => {
    if (!snapshot || !Array.isArray(snapshot.players)) return
    const colors = ['#f43f5e', '#3b82f6', '#10b981', '#f59e0b']
    const playersWithPresentation = snapshot.players.map((player, index) => ({
      ...player,
      avatar: (player.name || '?').charAt(0).toUpperCase(),
      color: colors[index % colors.length],
    }))
    setGameState({ ...snapshot, players: playersWithPresentation })
    if (snapshot.turnId !== undefined) setTurnId(snapshot.turnId)
    if (snapshot.turnTimeoutSeconds !== undefined) setTurnTime(snapshot.turnTimeoutSeconds)
    setRolled(snapshot.roomStatus === 'PLAYING' && !['AWAITING_ROLL', 'ORDER_ROLLING'].includes(snapshot.phase))
    setRolling(false)
    if (snapshot.roomStatus === 'FINISHED') {
      navigate(`/finish?roomId=${encodeURIComponent(roomId)}`, { replace: true, state: snapshot })
    }
  }, [navigate, roomId])

  useEffect(() => {
    if (!roomId) return undefined
    let cancelled = false
    api.get(`/api/v1/rooms/${encodeURIComponent(roomId)}`)
      .then((response) => {
        if (!cancelled) applySnapshot(parseGamePayload(response.data))
      })
      .catch((error) => {
        if (!cancelled) setToast(getApiError(error, 'Không thể tải dữ liệu phòng.'))
      })
    return () => { cancelled = true }
  }, [roomId, applySnapshot])

  useEffect(() => {
    const timer = window.setInterval(() => setTurnTime((time) => Math.max(0, time - 1)), 1000)
    return () => window.clearInterval(timer)
  }, [])

  useEffect(() => {
    if (!roomId || !playerId) return undefined
    const socket = createGameSocket({
      roomId,
      userId: playerId,
      onMessage: (message) => {
        const payload = parseGamePayload(message)
        if (message.type === 'GAME_STATE_SNAPSHOT') {
          applySnapshot(payload)
        } else if (payload.error || payload.message) {
          setToast(payload.message || payload.error)
          setRolling(false)
        }
      },
      onError: setToast,
    })
    socketRef.current = socket
    return () => socket.disconnect()
  }, [roomId, playerId, applySnapshot])

  const roll = () => {
    if (rolled || rolling) return
    setRolling(true)
    const sent = socketRef.current?.sendRoll(turnId)
    if (!sent) {
      setRolling(false)
      setToast('Chưa kết nối máy chủ trò chơi.')
    }
  }

  const endTurn = () => {
    if (!socketRef.current?.sendEndTurn(turnId)) setToast('Chưa kết nối máy chủ trò chơi.')
  }

  const buyProperty = () => {
    if (!socketRef.current?.sendBuy(turnId, current.position)) setToast('Chưa kết nối máy chủ trò chơi.')
  }

  const leaveRoom = async () => {
    try {
      await api.post(`/api/v1/rooms/${encodeURIComponent(roomId)}/leave`)
      navigate('/')
    } catch (error) {
      setToast(getApiError(error, 'Không thể rời phòng.'))
    }
  }

  const activatePowerUp = (item) => {
    if (!socketRef.current?.sendItem(turnId, item.id)) setToast('Chưa kết nối máy chủ trò chơi.')
  }

  const players = gameState?.players || []
  const tiles = gameState?.tiles || []
  const turnIndex = Math.max(0, players.findIndex((player) => player.id === gameState?.currentPlayerId))
  const current = players[turnIndex]
  const currentTile = tiles[current?.position]
  const dice = gameState?.lastDice ? [gameState.lastDice.dice1, gameState.lastDice.dice2] : [1, 1]
  const log = gameState?.timeline?.[0]?.message || gameState?.phase || ''
  const powerUps = current?.items || []

  if (!roomId || !gameState || !current) {
    return (
      <main className="party-game">
        <div className="game-toast">{toast || (!roomId ? 'Không có mã phòng để tải dữ liệu.' : 'Đang tải dữ liệu phòng từ máy chủ...')}</div>
        <button className="leave-button" onClick={() => navigate('/')}>Về sảnh</button>
      </main>
    )
  }

  return (
    <main className="party-game">
      <header className="party-topbar">
        <div className="party-brand"><div className="party-logo"><Dices size={20}/></div><div><div>MONOPOLY <b>PARTY</b></div><small>Tabletop Edition</small></div></div>
        <nav className="party-nav"><button className="active"><Gamepad2 size={14}/>Sảnh chơi</button><button><Trophy size={14}/>Bảng xếp hạng</button><button><BookOpen size={14}/>Hướng dẫn</button></nav>
        <div className="party-room-tools"><div className="room-pill"><b><i/>{roomId}</b><span>•</span><span><MapPin size={13}/>{gameState.roomName}</span></div><button className="icon-button"><Volume2 size={16}/></button><button className="leave-button" onClick={leaveRoom}><LogOut size={15}/><span>Rời phòng</span></button></div>
      </header>

      <div className="party-layout">
        <aside className="left-panel">
          <section className="glass-card turn-card">
            <div className="card-title"><span><Sparkles size={14}/>Lượt hiện tại</span><b><Timer size={14}/>{turnTime}s</b></div>
            <div className="active-player"><div className="active-avatar" style={{background:`linear-gradient(135deg,${current.color || '#7c3aed'},#7c3aed)`}}>{current.avatar}</div><div><h3>{current.name}{current.id === playerId && <em>BẠN</em>}</h3><p><i/>{gameState.phase}</p></div></div>
          </section>

          <section className="glass-card players-card"><div className="card-title"><span><Users size={14}/>Người chơi ({players.length}/{gameState.maxPlayers})</span><b>Vòng {gameState.completedRounds || 0}</b></div>
            <div className="players-list">{players.map((player,index)=><div className={`player-row ${index===turnIndex?'is-current':''}`} key={player.id}><div className="player-info"><div className="player-avatar" style={{background:player.color}}>{player.avatar}</div><div><h4>{player.name}{index===turnIndex&&<i/>}</h4><p><Home size={10}/>{player.ownedCount} đất <b>•</b>{tiles[player.position]?.name}</p></div></div><strong>${Number(player.money).toLocaleString()}</strong></div>)}</div>
          </section>

          <section className="glass-card log-card"><div className="card-title"><span><ScrollText size={14}/>Nhật ký ván đấu</span></div><div className="game-logs">{(gameState.timeline || []).slice(0, 4).map((entry) => <p key={entry.id}>{entry.message}</p>)}{gameState.timeline?.length === 0 && <p>{log}</p>}</div></section>
        </aside>

        <section className="board-stage">
          <Board players={players} tiles={tiles} currentPosition={current.position} onRoll={roll} dice={dice} rolled={rolled} rolling={rolling}/>
          <div className="status-pill"><div><i/><span>{log} • Đang ở ô <b>{currentTile?.name}</b></span></div><b>{gameState.activeEvents?.[0]?.name || ''}</b></div>
        </section>

        <aside className="right-panel">
          <section className="glass-card action-card-panel"><div className="card-title"><span><Zap size={14}/>Hành động</span><b className="phase-badge">{rolled?'Action Phase':'Awaiting Roll'}</b></div>
            <button className="side-action roll-action" onClick={roll} disabled={rolled||rolling||gameState.roomStatus !== 'PLAYING'||gameState.currentPlayerId !== playerId}><div><Dices size={20}/></div><span><strong>Gieo xúc xắc</strong><small>{rolling?'Đang tung...':'Nhấn để tung cặp xúc xắc'}</small></span></button>
            <button className={`side-action buy-action ${rolled?'enabled':''}`} disabled={!rolled||gameState.roomStatus !== 'PLAYING'} onClick={buyProperty}><div><Landmark size={20}/></div><span><strong>Mua bất động sản</strong><small>{rolled?'Có thể mua tại ô hiện tại':'Chưa thể mua ở ô này'}</small></span></button>
            {rolled&&gameState.roomStatus === 'PLAYING'&&<button className="end-turn" onClick={endTurn}><ArrowRightCircle size={16}/>Kết thúc lượt</button>}
          </section>

          <section className="glass-card inventory-card"><div className="card-title"><span><Backpack size={14}/>Vật phẩm</span><b>{powerUps.length} / 5</b></div><div className="inventory-grid">
            {powerUps.map((item) => {
              const Icon = item.id === 'MAGIC_DICE' ? Dices : item.id === 'RENT_SHIELD' ? ShieldCheck : item.id === 'ARREST_WARRANT' ? Magnet : item.id === 'FORTUNE_SWAP' ? Rocket : Zap
              return <button className={`power-${item.id === 'RENT_SHIELD' ? 'sky' : item.id === 'MAGIC_DICE' ? 'amber' : 'rose'}`} onClick={() => activatePowerUp(item)} key={item.id}><Icon size={20}/><span>{item.name}</span></button>
            })}
          </div></section>
        </aside>
      </div>
      {toast&&<div className="game-toast">{toast}</div>}
    </main>
  )
}
