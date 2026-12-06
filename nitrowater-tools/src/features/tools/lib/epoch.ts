/**
 * Epoch <-> wall-clock conversion helpers.
 *
 * <p>The tool has no backend and no timezone database of its own: a wall-clock string is
 * interpreted either as UTC or as the browser's local zone, both of which `Date` can resolve
 * exactly. An explicit suffix (`Z`, `+08:00`, `+0800`) always wins over the selected mode.</p>
 */

/** How a zone-less wall-clock string is interpreted. */
export type ZoneMode = 'utc' | 'local'

/** Parsed epoch value plus whether the source text carried its own zone. */
export interface ParsedDateTime {
  epochMs: number
  explicitZone: boolean
}

/** Parsed epoch number plus the magnitude used to pick a unit. */
export interface ParsedEpoch {
  epochMs: number
  unit: 'seconds' | 'milliseconds'
}

const DATE_TIME_RE =
  /^(\d{4})-(\d{1,2})-(\d{1,2})[ T](\d{1,2}):(\d{1,2})(?::(\d{1,2}))?(?:\.(\d{1,3}))?\s*(Z|[+-]\d{2}:?\d{2})?$/i

const EPOCH_RE = /^[+-]?\d+(?:\.\d+)?$/

/** UTC offsets are handled in whole minutes, so a timestamp never drifts by seconds. */
function offsetMinutes(text: string): number {
  if (/^z$/i.test(text)) return 0
  const sign = text.startsWith('-') ? -1 : 1
  const digits = text.replace(/^[+-]/, '').replace(':', '')
  const hours = Number(digits.slice(0, 2))
  const minutes = Number(digits.slice(2, 4))
  return sign * (hours * 60 + minutes)
}

/**
 * Parses a `YYYY-MM-DD HH:mm[:ss[.SSS]]` string, optionally suffixed with `Z` or `±HH:mm`.
 *
 * @param text wall-clock text typed by the user
 * @param mode how to read the text when it carries no zone suffix
 * @returns the epoch milliseconds, or `null` when the text is not a real date/time
 */
export function parseDateTime(text: string, mode: ZoneMode): ParsedDateTime | null {
  const match = DATE_TIME_RE.exec(text.trim())
  if (!match) return null

  const year = Number(match[1])
  const month = Number(match[2])
  const day = Number(match[3])
  const hour = Number(match[4])
  const minute = Number(match[5])
  const second = match[6] === undefined ? 0 : Number(match[6])
  const millis = match[7] === undefined ? 0 : Number(match[7].padEnd(3, '0'))
  const zone = match[8]

  if (month < 1 || month > 12) return null
  if (day < 1 || day > 31) return null
  if (hour > 23 || minute > 59 || second > 59) return null

  // `Date.UTC` rolls invalid days over into the next month; reject them instead of silently
  // turning 2026-02-31 into 2026-03-03.
  const probe = new Date(Date.UTC(year, month - 1, day, hour, minute, second, millis))
  if (probe.getUTCFullYear() !== year
    || probe.getUTCMonth() !== month - 1
    || probe.getUTCDate() !== day) {
    return null
  }

  if (zone) {
    return { epochMs: probe.getTime() - offsetMinutes(zone) * 60_000, explicitZone: true }
  }
  if (mode === 'utc') {
    return { epochMs: probe.getTime(), explicitZone: false }
  }
  return {
    epochMs: new Date(year, month - 1, day, hour, minute, second, millis).getTime(),
    explicitZone: false,
  }
}

/**
 * Parses a unix timestamp. Values below 1e11 (roughly year 5138 in seconds) are treated as
 * seconds, everything above as milliseconds — the same heuristic every online converter uses.
 *
 * @param text numeric timestamp typed by the user
 * @returns the epoch milliseconds and the inferred unit, or `null` when not numeric
 */
export function parseEpoch(text: string): ParsedEpoch | null {
  const trimmed = text.trim()
  if (!EPOCH_RE.test(trimmed)) return null

  const value = Number(trimmed)
  if (!Number.isFinite(value)) return null

  const unit: ParsedEpoch['unit'] = Math.abs(value) < 1e11 ? 'seconds' : 'milliseconds'
  const epochMs = unit === 'seconds' ? Math.round(value * 1000) : Math.round(value)
  return Number.isFinite(epochMs) ? { epochMs, unit } : null
}

function pad(value: number, length = 2): string {
  return String(value).padStart(length, '0')
}

function parts(epochMs: number, mode: ZoneMode): {
  year: number
  month: number
  day: number
  hour: number
  minute: number
  second: number
  millis: number
} {
  const date = new Date(epochMs)
  const local = mode === 'local'
  return {
    year: local ? date.getFullYear() : date.getUTCFullYear(),
    month: (local ? date.getMonth() : date.getUTCMonth()) + 1,
    day: local ? date.getDate() : date.getUTCDate(),
    hour: local ? date.getHours() : date.getUTCHours(),
    minute: local ? date.getMinutes() : date.getUTCMinutes(),
    second: local ? date.getSeconds() : date.getUTCSeconds(),
    millis: local ? date.getMilliseconds() : date.getUTCMilliseconds(),
  }
}

/**
 * @param epochMs epoch milliseconds
 * @param mode UTC or the browser's local zone
 * @returns `YYYY-MM-DD HH:mm:ss`
 */
export function formatDateTime(epochMs: number, mode: ZoneMode): string {
  const p = parts(epochMs, mode)
  return `${pad(p.year, 4)}-${pad(p.month)}-${pad(p.day)} ${pad(p.hour)}:${pad(p.minute)}:${pad(p.second)}`
}

/**
 * @param epochMs epoch milliseconds
 * @returns `YYYY-MM-DDTHH:mm:ss.SSSZ`
 */
export function formatIso(epochMs: number): string {
  return new Date(epochMs).toISOString()
}

/**
 * @param epochMs epoch milliseconds
 * @returns RFC 2822 / HTTP-date wire form
 */
export function formatRfc2822(epochMs: number): string {
  return new Date(epochMs).toUTCString()
}

/**
 * Human readable offset of the browser zone, e.g. `UTC+08:00` (negative offsets keep the sign).
 *
 * @param at epoch milliseconds at which to evaluate the offset (DST-aware)
 * @returns the zone label used in the UI
 */
export function localOffsetLabel(at: number = Date.now()): string {
  const minutes = -new Date(at).getTimezoneOffset()
  const sign = minutes < 0 ? '-' : '+'
  const absolute = Math.abs(minutes)
  return `UTC${sign}${pad(Math.floor(absolute / 60))}:${pad(absolute % 60)}`
}

/**
 * @param epochMs epoch milliseconds
 * @returns relative wording such as `3 天前`, using the browser locale
 */
export function formatRelative(epochMs: number): string {
  const deltaSeconds = Math.round((epochMs - Date.now()) / 1000)
  const absolute = Math.abs(deltaSeconds)
  const formatter = new Intl.RelativeTimeFormat('zh-CN', { numeric: 'auto' })

  if (absolute < 60) return formatter.format(deltaSeconds, 'second')
  if (absolute < 3600) return formatter.format(Math.round(deltaSeconds / 60), 'minute')
  if (absolute < 86_400) return formatter.format(Math.round(deltaSeconds / 3600), 'hour')
  if (absolute < 2_592_000) return formatter.format(Math.round(deltaSeconds / 86_400), 'day')
  if (absolute < 31_536_000) return formatter.format(Math.round(deltaSeconds / 2_592_000), 'month')
  return formatter.format(Math.round(deltaSeconds / 31_536_000), 'year')
}
