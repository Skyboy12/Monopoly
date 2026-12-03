import { useEffect, useState } from 'react'
import { useLocation, useNavigate, useSearchParams } from 'react-router-dom'
import { Crown, Building2, Coins, RotateCcw, LogOut, PackageOpen } from 'lucide-react'
import Logo from '../../components/Logo'
import api, { getApiError, parseGamePayload } from '../../plugins/api'

const playerColors = ['#f43f5e', '#3b82f6', '#10b981', '#f59e0b']

function calculateStandings(snapshot) {
  const assetValues = {}
  const propertyCounts = {}
  for (const tile of snapshot.tiles || []) {
    if (!tile.ownerId) continue
    const buildingValue = tile.type === 'RAILROAD'
      ? (tile.upgradeLevel || 0) * (tile.buildingCost || 100000)
      : tile.hasHotel
        ? 5 * (tile.buildingCost || 0)
        : (tile.houseCount || 0) * (tile.buildingCost || 0)
    assetValues[tile.ownerId] = (assetValues[tile.ownerId] || 0) + (tile.price || 0) + buildingValue
    propertyCounts[tile.ownerId] = (propertyCounts[tile.ownerId] || 0) + 1
  }

  return (snapshot.players || [])
    .map((player, index) => ({
      ...player,
      rank: 0,
      avatar: (player.name || '?').charAt(0).toUpperCase(),
      color: playerColors[index % playerColors.length],
      cash: Number(player.money || 0),
      assets: assetValues[player.id] || 0,
      properties: propertyCounts[player.id] || 0,
      rounds: Number(snapshot.completedRounds || 0),
      itemsRemaining: Array.isArray(player.items) ? player.items.length : 0,
    }))
    .sort((a, b) => {
      if (snapshot.winnerId && (a.id === snapshot.winnerId) !== (b.id === snapshot.winnerId)) {
        return a.id === snapshot.winnerId ? -1 : 1
      }
      return (b.cash + b.assets) - (a.cash + a.assets)
    })
    .map((player, index) => ({ ...player, rank: index + 1 }))
}

export default function FinishPage() {
  const navigate = useNavigate()
  const location = useLocation()
  const [searchParams] = useSearchParams()
  const roomId = searchParams.get('roomId') || location.state?.roomId || ''
  const [snapshot, setSnapshot] = useState(
    location.state?.players?.length ? location.state : null,
  )
  const [loading, setLoading] = useState(!location.state?.players?.length && Boolean(roomId))
  const [error, setError] = useState('')

  useEffect(() => {
    if (snapshot || !roomId) return undefined
    let cancelled = false
    api.get(`/api/v1/rooms/${encodeURIComponent(roomId)}`)
      .then((response) => {
        if (!cancelled) setSnapshot(parseGamePayload(response.data))
      })
      .catch((requestError) => {
        if (!cancelled) setError(getApiError(requestError, 'Không thể tải kết quả trận đấu.'))
      })
      .finally(() => {
        if (!cancelled) setLoading(false)
      })
    return () => { cancelled = true }
  }, [roomId, snapshot])

  const players = snapshot?.roomStatus === 'FINISHED' ? calculateStandings(snapshot) : []
  const winner = players.find((player) => player.id === snapshot?.winnerId) || players[0]
  const topThree = [players[1], winner, players[2]].filter(Boolean)

  if (!winner) {
    return (
      <main className="finish-page victory-page">
        <div className="victory-glow" />
        <div className="victory-shell">
          <header className="victory-header"><Logo /><div><span>Trạng thái trận đấu</span><strong>{loading ? 'Đang tải kết quả...' : 'Chưa có dữ liệu trận đấu'}</strong></div></header>
          <section className="podium-section"><h1>{error || (snapshot ? 'Ván đấu chưa kết thúc.' : 'Kết quả sẽ hiện ở đây khi máy chủ có dữ liệu trận đấu.')}</h1></section>
          <div className="finish-actions"><button className="secondary finish-secondary" onClick={() => navigate('/')}><LogOut size={17}/>Về sảnh chơi</button></div>
        </div>
      </main>
    )
  }

  return (
    <main className="finish-page victory-page">
      <div className="victory-glow" />
      <div className="victory-shell">
        <header className="victory-header"><Logo /><div><span>Ván đấu kết thúc</span><strong>{roomId} · {snapshot.roomName || 'Monopoly Party'}</strong></div></header>
        <section className="podium-section">
          <div className="victory-title"><span>NGƯỜI CHIẾN THẮNG</span><h1><Crown size={24}/> {winner.name}</h1><p>Tổng tài sản ${(winner.cash + winner.assets).toLocaleString()}</p></div>
          <div className="podium">
            {topThree.map((player) => (
              <div className={`podium-player rank-${player.rank}`} key={player.id}>
                {player.rank === 1 && <Crown className="podium-crown" size={38}/>}<span className="podium-rank">Hạng {player.rank}</span>
                <div className="podium-avatar" style={{background:`linear-gradient(135deg,${player.color},#4c1d95)`}}>{player.avatar}</div>
                <h3>{player.name}</h3><strong>${(player.cash + player.assets).toLocaleString()}</strong><small><Building2 size={12}/>{player.properties} bất động sản</small>
              </div>
            ))}
          </div>
        </section>

        <section className="match-stats-card">
          <div className="stats-card-title"><div><Coins size={16}/><span>Thống kê trận đấu</span></div><b>{snapshot.completedRounds || 0} vòng</b></div>
          <div className="stats-table" role="table">
            <div className="stats-row stats-head" role="row"><span>Người chơi</span><span>Vòng đi</span><span>Tiền mặt</span><span>Tài sản</span><span>Vật phẩm còn</span></div>
            {players.map((player) => (
              <div className="stats-row" role="row" key={player.id}><div className="stats-player"><span style={{background:player.color}}>{player.avatar}</span><b>{player.name}</b>{player.rank===1&&<em>Vô địch</em>}</div><span>{player.rounds}</span><span>${player.cash.toLocaleString()}</span><span>${player.assets.toLocaleString()}</span><span><PackageOpen size={13}/>{player.itemsRemaining}</span></div>
            ))}
          </div>
        </section>
        <div className="finish-actions"><button className="secondary finish-secondary" onClick={() => navigate('/')}><LogOut size={17}/>Về sảnh chơi</button><button className="primary finish-primary" onClick={() => navigate('/')}><RotateCcw size={17}/>Chơi lại ván mới</button></div>
      </div>
    </main>
  )
}
