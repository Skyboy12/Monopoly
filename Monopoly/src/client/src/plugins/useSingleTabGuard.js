import { useCallback, useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import {
  broadcastTabMessage,
  getTabId,
  performSessionTakeover,
  readStoredUserId,
  subscribeTabMessages,
} from './sessionGuard'

export function useSingleTabGuard({ userId: explicitUserId = '', onBeforeRedirect } = {}) {
  const navigate = useNavigate()
  const [tabConflict, setTabConflict] = useState(false)
  const [takingOver, setTakingOver] = useState(false)
  const [takeoverError, setTakeoverError] = useState('')
  const conflictOpenRef = useRef(false)
  const onBeforeRedirectRef = useRef(onBeforeRedirect)

  useEffect(() => {
    onBeforeRedirectRef.current = onBeforeRedirect
  }, [onBeforeRedirect])

  useEffect(() => {
    conflictOpenRef.current = tabConflict
  }, [tabConflict])

  const resolvedUserId = String(explicitUserId || readStoredUserId() || '')

  useEffect(() => {
    const token = localStorage.getItem('accessToken')
    if (!token || !resolvedUserId) return undefined

    const handleRevoked = () => {
      onBeforeRedirectRef.current?.()
      navigate('/login', { replace: true })
    }
    window.addEventListener('monopoly:session-revoked', handleRevoked)

    const unsubscribe = subscribeTabMessages((msg) => {
      if (!msg || String(msg.userId || '') !== resolvedUserId) return
      if (msg.type === 'TAB_HELLO') {
        if (!conflictOpenRef.current) {
          broadcastTabMessage('TAB_ALIVE', {
            targetTabId: msg.tabId,
            userId: resolvedUserId,
            sessionId: localStorage.getItem('sessionId') || '',
          })
        }
      } else if (msg.type === 'TAB_ALIVE') {
        if (!msg.targetTabId || msg.targetTabId === getTabId()) {
          setTabConflict(true)
        }
      } else if (msg.type === 'TAB_TAKEOVER') {
        sessionStorage.setItem(
          'authNotice',
          'Tài khoản đã xác nhận đăng nhập trên tab hoặc thiết bị khác. Phiên tại đây đã đăng xuất.',
        )
        sessionStorage.removeItem('activeRoomId')
        onBeforeRedirectRef.current?.()
        navigate('/login', { replace: true })
      }
    })

    broadcastTabMessage('TAB_HELLO', { userId: resolvedUserId })

    return () => {
      window.removeEventListener('monopoly:session-revoked', handleRevoked)
      unsubscribe()
    }
  }, [resolvedUserId, navigate])

  const confirmTakeover = useCallback(async () => {
    if (takingOver) return
    setTakingOver(true)
    setTakeoverError('')
    try {
      await performSessionTakeover()
      setTabConflict(false)
    } catch (error) {
      setTakeoverError(error?.message || 'Không thể tiếp quản phiên đăng nhập.')
    } finally {
      setTakingOver(false)
    }
  }, [takingOver])

  const cancelTakeover = useCallback(() => {
    setTabConflict(false)
    sessionStorage.setItem('authNotice', 'Đã hủy mở thêm tab đăng nhập trùng tài khoản.')
    sessionStorage.removeItem('activeRoomId')
    onBeforeRedirectRef.current?.()
    navigate('/login', { replace: true })
  }, [navigate])

  return {
    tabConflict,
    takingOver,
    takeoverError,
    confirmTakeover,
    cancelTakeover,
  }
}
