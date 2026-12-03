import { useState } from 'react'

export default function CreateRoomModal({ open, onClose, onCreate }) {
  const [roomName, setRoomName] = useState('')
  const [maxPlayers, setMaxPlayers] = useState(4)

  if (!open) return null

  return (
    <div className="modal-backdrop" onClick={onClose}>
      <div className="create-modal" onClick={(event) => event.stopPropagation()}>
        <button className="modal-close" onClick={onClose}>×</button>
        <p className="eyebrow">Tạo phòng mới</p>
        <h2>Thiết lập ván đấu</h2>
        <label>Tên phòng<input value={roomName} onChange={(event) => setRoomName(event.target.value)} placeholder="Nhập tên phòng" /></label>
        <div className="modal-grid">
          <label>Số người<select value={maxPlayers} onChange={(event) => setMaxPlayers(Number(event.target.value))}><option value="2">2</option><option value="3">3</option><option value="4">4</option></select></label>
        </div>
        <button className="primary wide" onClick={() => onCreate({ roomName: roomName.trim(), maxPlayers })}>Tạo &amp; vào phòng</button>
      </div>
    </div>
  )
}
