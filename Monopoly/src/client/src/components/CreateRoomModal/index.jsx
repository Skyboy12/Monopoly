import { useState } from 'react'
import { Eye, EyeOff, Lock } from 'lucide-react'

export default function CreateRoomModal({
  open,
  onClose,
  onCreate,
  loading = false,
  serverError = '',
}) {
  const [roomName, setRoomName] = useState('')
  const [maxPlayers, setMaxPlayers] = useState(4)
  const [password, setPassword] = useState('')
  const [showPassword, setShowPassword] = useState(false)
  const [localError, setLocalError] = useState('')

  if (!open) return null

  const handleSubmit = (event) => {
    event.preventDefault()
    const trimmed = roomName.trim()
    if (!trimmed) {
      setLocalError('Vui lòng nhập tên phòng.')
      return
    }
    setLocalError('')
    const trimmedPassword = password.trim()
    onCreate({
      roomName: trimmed,
      maxPlayers: Number(maxPlayers),
      ...(trimmedPassword ? { password: trimmedPassword } : {}),
    })
  }

  const displayedError = localError || serverError

  return (
    <div className="modal-backdrop" onClick={onClose}>
      <form
        className="create-modal"
        onClick={(event) => event.stopPropagation()}
        onSubmit={handleSubmit}
      >
        <button type="button" className="modal-close" onClick={onClose} aria-label="Đóng">
          ×
        </button>
        <p className="eyebrow">Tạo phòng mới</p>
        <h2>Thiết lập ván đấu</h2>
        {displayedError && <div className="modal-error">{displayedError}</div>}
        <label>
          Tên phòng
          <input
            value={roomName}
            onChange={(event) => setRoomName(event.target.value)}
            placeholder="VD: Bàn cờ Monopoly Party"
            maxLength={50}
            autoFocus
          />
        </label>
        <label>
          Số người tối đa
          <select
            value={maxPlayers}
            onChange={(event) => setMaxPlayers(Number(event.target.value))}
          >
            <option value={2}>2 người</option>
            <option value={3}>3 người</option>
            <option value={4}>4 người</option>
          </select>
        </label>
        <label>
          <span className="modal-label-inline">
            <Lock size={13} /> Mật khẩu phòng (tùy chọn)
          </span>
          <div className="password-input-wrap">
            <input
              type={showPassword ? 'text' : 'password'}
              value={password}
              onChange={(event) => setPassword(event.target.value)}
              placeholder="Để trống nếu phòng công khai"
              maxLength={64}
              autoComplete="new-password"
            />
            <button
              type="button"
              className="password-toggle-btn"
              onClick={() => setShowPassword((prev) => !prev)}
              aria-label={showPassword ? 'Ẩn mật khẩu' : 'Hiện mật khẩu'}
              title={showPassword ? 'Ẩn mật khẩu' : 'Hiện mật khẩu'}
            >
              {showPassword ? <EyeOff size={16} /> : <Eye size={16} />}
            </button>
          </div>
          <small className="modal-field-hint">Để trống nếu phòng công khai</small>
        </label>
        <button type="submit" className="primary wide" disabled={loading}>
          {loading ? 'Đang tạo phòng...' : 'Tạo & vào phòng'}
        </button>
      </form>
    </div>
  )
}
