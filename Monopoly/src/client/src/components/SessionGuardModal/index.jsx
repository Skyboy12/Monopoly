import { AlertTriangle } from 'lucide-react'

export default function SessionGuardModal({
  open,
  takingOver = false,
  errorMsg = '',
  onConfirm,
  onCancel,
}) {
  if (!open) return null

  return (
    <div className="modal-backdrop" role="dialog" aria-modal="true" aria-label="Xác nhận phiên đăng nhập">
      <div className="confirm-modal">
        <p className="eyebrow">Cảnh báo đa tab / đa thiết bị</p>
        <h2>
          <AlertTriangle size={18} style={{ verticalAlign: '-3px', marginRight: 6, color: '#fbbf24' }} />
          Phát hiện phiên đang hoạt động
        </h2>
        <p>Bạn có xác nhận đăng nhập không. Thiết bị khác sẽ tự động đăng xuất</p>
        {errorMsg && <div className="modal-error">{errorMsg}</div>}
        <div className="confirm-modal-actions">
          <button
            type="button"
            className="confirm-secondary"
            disabled={takingOver}
            onClick={onCancel}
          >
            Hủy
          </button>
          <button
            type="button"
            className="confirm-primary"
            disabled={takingOver}
            onClick={onConfirm}
          >
            {takingOver ? 'Đang chuyển phiên...' : 'Xác nhận đăng nhập'}
          </button>
        </div>
      </div>
    </div>
  )
}
