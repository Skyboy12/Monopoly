import { useCallback, useEffect, useRef, useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import {
  ArrowLeft,
  ChevronLeft,
  ChevronRight,
  FileText,
  Pause,
  Play,
  RotateCcw,
  ScrollText,
  ShieldCheck,
  SkipForward,
  Upload,
  Users,
} from 'lucide-react'
import Board from '../../components/Board'
import Logo from '../../components/Logo'
import { parseMatchLogFile } from '../../plugins/logReplayParser'
import { getMatchLogText, listCachedMatches } from '../../plugins/matchLogCache'
import { formatMoney } from '../../utils/money'

const SPEED_OPTIONS = [0.5, 1, 2, 4]

export default function ReplayPage() {
  const navigate = useNavigate()
  const [searchParams] = useSearchParams()
  const roomIdParam = searchParams.get('roomId') || ''

  const [replayData, setReplayData] = useState(null)
  const [fileName, setFileName] = useState('')
  const [parseError, setParseError] = useState('')
  const [stepIndex, setStepIndex] = useState(0)
  const [playing, setPlaying] = useState(false)
  const [speed, setSpeed] = useState(1)
  const [dragOver, setDragOver] = useState(false)
  const [highlightedPlayerId, setHighlightedPlayerId] = useState(null)
  const [cachedMatches, setCachedMatches] = useState(() => listCachedMatches())

  const fileInputRef = useRef(null)
  const activeLogItemRef = useRef(null)

  const loadRawLogText = useCallback((rawText, label = 'match-log.txt') => {
    try {
      const parsed = parseMatchLogFile(rawText)
      setReplayData(parsed)
      setFileName(label)
      setParseError('')
      setStepIndex(0)
      setPlaying(false)
      setHighlightedPlayerId(null)
    } catch (err) {
      setParseError(err?.message || 'Không thể đọc tệp log.')
    }
  }, [])

  const loadFromCachedRoom = useCallback(
    async (roomId, roomName = '') => {
      const txt = await getMatchLogText(roomId)
      if (!txt) {
        setParseError(`Không tìm thấy dữ liệu log trong bộ nhớ trình duyệt cho phòng ${roomId}.`)
        return
      }
      loadRawLogText(txt, `${roomName || roomId}.txt`)
    },
    [loadRawLogText],
  )

  useEffect(() => {
    if (roomIdParam) {
      Promise.resolve().then(() => {
        void loadFromCachedRoom(roomIdParam)
      })
    }
  }, [roomIdParam, loadFromCachedRoom])

  const totalFrames = replayData ? replayData.frames.length : 0
  const maxStep = Math.max(0, totalFrames - 1)
  const currentFrame = replayData ? replayData.frames[Math.min(stepIndex, maxStep)] : null

  useEffect(() => {
    if (!playing || !replayData || stepIndex >= maxStep) return undefined
    const intervalMs = Math.max(180, Math.round(1100 / speed))
    const timer = window.setTimeout(() => {
      setStepIndex((prev) => {
        if (prev + 1 >= maxStep) {
          setPlaying(false)
          return maxStep
        }
        return prev + 1
      })
    }, intervalMs)
    return () => window.clearTimeout(timer)
  }, [playing, replayData, stepIndex, maxStep, speed])

  useEffect(() => {
    if (activeLogItemRef.current) {
      activeLogItemRef.current.scrollIntoView({ block: 'nearest', behavior: 'smooth' })
    }
  }, [stepIndex])

  useEffect(() => {
    if (!replayData) return undefined
    const onKeyDown = (event) => {
      const tag = event.target?.tagName
      if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return
      if (event.code === 'Space') {
        event.preventDefault()
        setPlaying((prev) => {
          if (!prev && stepIndex >= maxStep) setStepIndex(0)
          return !prev
        })
      } else if (event.code === 'ArrowRight') {
        event.preventDefault()
        setPlaying(false)
        setStepIndex((prev) => Math.min(maxStep, prev + 1))
      } else if (event.code === 'ArrowLeft') {
        event.preventDefault()
        setPlaying(false)
        setStepIndex((prev) => Math.max(0, prev - 1))
      }
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [replayData, stepIndex, maxStep])

  const handleFile = async (file) => {
    if (!file) return
    try {
      const content = await file.text()
      loadRawLogText(content, file.name)
    } catch {
      setParseError('Không thể đọc nội dung tệp đã chọn.')
    }
  }

  const handleDrop = (event) => {
    event.preventDefault()
    setDragOver(false)
    const file = event.dataTransfer?.files?.[0]
    if (file) void handleFile(file)
  }

  const resetReplay = () => {
    setReplayData(null)
    setFileName('')
    setParseError('')
    setStepIndex(0)
    setPlaying(false)
    setCachedMatches(listCachedMatches())
  }

  return (
    <main className="replay-page">
      <header className="replay-topbar">
        <div className="replay-topbar-left">
          <button type="button" className="replay-back-btn" onClick={() => navigate('/')}>
            <ArrowLeft size={16} />
            Về sảnh
          </button>
          <Logo small />
          <div className="replay-title-wrap">
            <h1>Xem lại ván đấu (Client Replay)</h1>
            <span className="replay-privacy-badge">
              <ShieldCheck size={13} />
              Xử lý 100% trên trình duyệt — không gửi tệp lên máy chủ
            </span>
          </div>
        </div>
        {replayData && (
          <div className="replay-topbar-right">
            <span className="replay-file-pill">
              <FileText size={14} />
              {replayData.meta.roomName} ({fileName})
            </span>
            <button type="button" className="replay-upload-other-btn" onClick={resetReplay}>
              <Upload size={14} />
              Tải file log khác
            </button>
          </div>
        )}
      </header>

      {!replayData ? (
        <section className="replay-upload-shell">
          <div
            className={`replay-upload-card ${dragOver ? 'is-dragover' : ''}`}
            onDragOver={(e) => {
              e.preventDefault()
              setDragOver(true)
            }}
            onDragLeave={() => setDragOver(false)}
            onDrop={handleDrop}
          >
            <div className="replay-upload-icon">
              <Upload size={30} />
            </div>
            <h2>Tải tệp nhật ký ván đấu (.txt)</h2>
            <p>
              Kéo thả tệp <code>monopoly-log-*.txt</code> vào đây hoặc nhấn nút bên dưới để tái hiện
              lại toàn bộ diễn biến bàn cờ ngay trên trình duyệt.
            </p>
            <input
              ref={fileInputRef}
              type="file"
              accept=".txt,.log,text/plain"
              style={{ display: 'none' }}
              onChange={(e) => {
                const f = e.target.files?.[0]
                if (f) void handleFile(f)
                e.target.value = ''
              }}
            />
            <button
              type="button"
              className="primary replay-pick-btn"
              onClick={() => fileInputRef.current?.click()}
            >
              <Upload size={16} />
              Chọn tệp log từ máy
            </button>
            {parseError && (
              <div className="replay-error-banner" role="alert">
                {parseError}
              </div>
            )}

            {cachedMatches.length > 0 && (
              <div className="replay-cached-section">
                <h3>Hoặc mở nhanh nhật ký đang lưu tạm trên trình duyệt:</h3>
                <div className="replay-cached-list">
                  {cachedMatches.map((m) => (
                    <button
                      type="button"
                      key={m.roomId}
                      className="replay-cached-item"
                      onClick={() => void loadFromCachedRoom(m.roomId, m.roomName)}
                    >
                      <FileText size={14} />
                      <span>
                        <strong>{m.roomName}</strong> ({m.roomId}) • {m.turnId} lượt
                      </span>
                    </button>
                  ))}
                </div>
              </div>
            )}
          </div>
        </section>
      ) : (
        <div className="replay-workspace">
          <div className="replay-board-col">
            <Board
              tiles={currentFrame.tiles}
              players={currentFrame.players}
              currentPlayerId={currentFrame.currentPlayerId}
              myPlayerId=""
              dice={currentFrame.dice}
              canRoll={false}
              rolling={false}
              isMyTurn={false}
              canBuy={false}
              canBuyout={false}
              canUpgrade={false}
              canPayBail={false}
              canEndTurn={false}
              roomStatus={currentFrame.roomStatus}
              phase={currentFrame.phase}
              statusHeadline={currentFrame.message}
              jackpotPool={currentFrame.jackpotPool}
              rentMultiplier={currentFrame.rentMultiplier}
              highlightedPlayerId={highlightedPlayerId}
              lastRollerName={currentFrame.lastRollerName}
              centerEvent={currentFrame.centerEvent}
            />

            <div className="replay-controls">
              <div className="replay-controls-row">
                <div className="replay-btn-group">
                  <button
                    type="button"
                    className="replay-ctrl-btn"
                    title="Về đầu"
                    onClick={() => {
                      setPlaying(false)
                      setStepIndex(0)
                    }}
                  >
                    <RotateCcw size={16} />
                  </button>
                  <button
                    type="button"
                    className="replay-ctrl-btn"
                    title="Lùi 1 bước (←)"
                    disabled={stepIndex <= 0}
                    onClick={() => {
                      setPlaying(false)
                      setStepIndex((p) => Math.max(0, p - 1))
                    }}
                  >
                    <ChevronLeft size={18} />
                  </button>
                  <button
                    type="button"
                    className="replay-play-btn"
                    onClick={() => {
                      if (!playing && stepIndex >= maxStep) {
                        setStepIndex(0)
                      }
                      setPlaying((p) => !p)
                    }}
                  >
                    {playing ? <Pause size={16} /> : <Play size={16} />}
                    {playing ? 'Tạm dừng' : stepIndex >= maxStep ? 'Phát lại' : 'Phát'}
                  </button>
                  <button
                    type="button"
                    className="replay-ctrl-btn"
                    title="Tiến 1 bước (→)"
                    disabled={stepIndex >= maxStep}
                    onClick={() => {
                      setPlaying(false)
                      setStepIndex((p) => Math.min(maxStep, p + 1))
                    }}
                  >
                    <ChevronRight size={18} />
                  </button>
                  <button
                    type="button"
                    className="replay-ctrl-btn"
                    title="Tới cuối"
                    onClick={() => {
                      setPlaying(false)
                      setStepIndex(maxStep)
                    }}
                  >
                    <SkipForward size={16} />
                  </button>
                </div>

                <div className="replay-speed-group">
                  <span>Tốc độ:</span>
                  {SPEED_OPTIONS.map((sp) => (
                    <button
                      type="button"
                      key={sp}
                      className={`replay-speed-btn ${speed === sp ? 'active' : ''}`}
                      onClick={() => setSpeed(sp)}
                    >
                      {sp}x
                    </button>
                  ))}
                </div>

                <div className="replay-step-meta">
                  <span>
                    Bước <strong>{stepIndex}</strong>/{maxStep}
                  </span>
                  <span>•</span>
                  <span>
                    Turn <strong>#{currentFrame.turnId}</strong>
                  </span>
                  <span>•</span>
                  <span>{currentFrame.time}</span>
                </div>
              </div>

              <input
                type="range"
                className="replay-scrubber"
                min={0}
                max={maxStep}
                value={stepIndex}
                onChange={(e) => {
                  setPlaying(false)
                  setStepIndex(Number(e.target.value))
                }}
                aria-label="Thanh tua diễn biến ván đấu"
              />
            </div>
          </div>

          <aside className="replay-sidebar">
            <section className="glass-card replay-players-card">
              <div className="card-title">
                <span>
                  <Users size={14} />
                  Người chơi ({currentFrame.players.length})
                </span>
                <b>Turn #{currentFrame.turnId}</b>
              </div>
              <div className="replay-players-list">
                {currentFrame.players.map((p) => {
                  const isTurn = p.id === currentFrame.currentPlayerId
                  const isHigh = p.id === highlightedPlayerId
                  return (
                    <button
                      type="button"
                      key={p.id}
                      className={`replay-player-row ${isTurn ? 'is-turn' : ''} ${isHigh ? 'is-highlighted' : ''}`}
                      onClick={() => setHighlightedPlayerId((prev) => (prev === p.id ? null : p.id))}
                    >
                      <span className="replay-player-avatar" style={{ background: p.color }}>
                        {p.avatar}
                      </span>
                      <div className="replay-player-info">
                        <strong>
                          {p.name}
                          {p.isBot ? ' [Bot]' : ''}
                        </strong>
                        <small>
                          {p.status} • {(p.ownedTiles || []).length} ô đất
                        </small>
                      </div>
                      <span className="replay-player-money">{formatMoney(p.money)}</span>
                    </button>
                  )
                })}
              </div>
            </section>

            <section className="glass-card replay-log-card">
              <div className="card-title">
                <span>
                  <ScrollText size={14} />
                  Diễn biến ({maxStep} sự kiện)
                </span>
              </div>
              <div className="replay-log-list">
                {replayData.frames.map((frame) => {
                  const isActive = frame.stepIndex === stepIndex
                  return (
                    <button
                      type="button"
                      key={frame.stepIndex}
                      ref={isActive ? activeLogItemRef : null}
                      className={`replay-log-item ${isActive ? 'is-active' : ''}`}
                      onClick={() => {
                        setPlaying(false)
                        setStepIndex(frame.stepIndex)
                      }}
                    >
                      <span className="replay-log-time">[{frame.time}]</span>
                      <span className="replay-log-msg">{frame.message}</span>
                    </button>
                  )
                })}
              </div>
            </section>
          </aside>
        </div>
      )}
    </main>
  )
}
