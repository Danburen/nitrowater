import type { InstanceCredentialStatus } from '../../api/instance'

/**
 * @param value ISO timestamp, or null
 * @param withSeconds include seconds in the rendered clock
 * @returns a local `YYYY-MM-DD HH:mm[:ss]` label, or an em dash
 */
export function formatTime(value: string | null, withSeconds = false): string {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return '—'
  const options: Intl.DateTimeFormatOptions = {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  }
  if (withSeconds) options.second = '2-digit'
  return date.toLocaleString('zh-CN', options)
}

/** @param status credential lifecycle @returns its Chinese display label */
export function credentialStatusLabel(status: InstanceCredentialStatus): string {
  return status === 'ACTIVE' ? '有效' : '已销毁'
}
