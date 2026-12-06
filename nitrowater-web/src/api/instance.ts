/**
 * Client for VeloChatX instance credentials and their registry.
 *
 * <p>Two surfaces share one implementation: the admin console can issue keys for any user and see
 * every key ({@code /api/admin/instance-credentials}), while a signed-in user manages only their own
 * keys ({@code /api/ui/instance-credentials}). The server derives the owner from the session on the
 * self-service surface, so no {@code ownerUid} is ever sent there.</p>
 *
 * <p>All calls go through {@link apiFetch} so the BFF session, CSRF header and device fingerprint are
 * attached consistently. The plaintext api-key is only returned by the issue call and is never
 * stored client-side beyond the dialog that shows it once.</p>
 */
import { apiFetch } from '../auth/bff'
import { readJson, readVoid } from './envelope'
import type { Page } from './types'

/** Lifecycle of an api-key; mirrors `InstanceCredentialStatus` on the server. */
export type InstanceCredentialStatus = 'ACTIVE' | 'ROTATED' | 'REVOKED'

/** Masked credential row (never includes the key hash or plaintext). */
export interface InstanceCredential {
  id: number
  keyId: string
  keyPrefix: string
  keyLast4: string
  scopes: string[]
  status: InstanceCredentialStatus
  ownerUid: number | null
  remark: string | null
  createdAt: string | null
  revokedAt: string | null
  lastUsedAt: string | null
}

/** One page of masked credentials: `ApiResponse<Page<...>>`. */
export type InstanceCredentialPage = Page<InstanceCredential>

/** The one-time issue result. */
export interface InstanceIssueResult {
  credential: InstanceCredential
  apiKey: string
}

/** A registered VeloChatX machine under a credential. */
export interface InstanceRegistryItem {
  id: number
  instanceId: string
  displayName: string
  bootId: string | null
  ownerUid: number | null
  firstSeenAt: string | null
  lastSeenAt: string | null
}

/** One page of instances under a credential. */
export type InstanceRegistryPage = Page<InstanceRegistryItem>

/** Scopes understood by the server; empty selection means all scopes. */
export const INSTANCE_SCOPES = [
  { value: 'telemetry:write', label: '状态上报' },
  { value: 'rpc:execute', label: '远程命令' },
] as const

/** RPC methods a plugin may be asked to execute; mirrored from the design contract. */
export const INSTANCE_COMMANDS = [
  { value: 'status', label: '运行状态', requiresParams: false },
  { value: 'onlinePlayers', label: '在线玩家', requiresParams: false },
  { value: 'broadcast', label: '广播消息', requiresParams: true },
  { value: 'reload', label: '重载插件', requiresParams: false },
] as const

/** Result frame pushed on the browser SSE after V posts a command result. */
export interface InstanceCommandResult {
  commandId: string
  result: string
  data: unknown
  error: string | null
  receivedAt: string | null
}

interface CredentialListParams {
  q?: string
  status?: InstanceCredentialStatus
  page?: number
  size?: number
}

interface CredentialIssuePayload {
  remark?: string | null
  /** Admin only — stripped from the self-service request body. */
  ownerUid?: number | null
  scopes?: string[]
}

function jsonBody(payload: unknown): RequestInit {
  return {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(payload),
  }
}

/**
 * Builds one credential API against a base path.
 *
 * @param base        endpoint prefix
 * @param selfService when true, never sends an owner uid and uses the caller's identity
 */
function credentialApi(base: string, selfService: boolean) {
  return {
    /** @returns one page of masked credentials, newest first */
    async list(params: CredentialListParams = {}): Promise<InstanceCredentialPage> {
      const sp = new URLSearchParams()
      if (params.q) sp.set('q', params.q)
      if (params.status) sp.set('status', params.status)
      sp.set('page', String(params.page ?? 0))
      sp.set('size', String(params.size ?? 20))
      return readJson<InstanceCredentialPage>(
        await apiFetch(`${base}?${sp.toString()}`),
      )
    },

    /** Issues a key; the plaintext in the response is the only copy the server ever returns. */
    async issue(payload: CredentialIssuePayload): Promise<InstanceIssueResult> {
      const body = selfService
        ? { remark: payload.remark ?? null, scopes: payload.scopes ?? [] }
        : payload
      return readJson<InstanceIssueResult>(
        await apiFetch(base, jsonBody(body)),
      )
    },

    /** Revokes a key immediately (in-memory cache entries expire on the next heartbeat). */
    async revoke(id: number): Promise<void> {
      return readVoid(await apiFetch(`${base}/${id}/revoke`, { method: 'POST' }))
    },

    /** @returns the live instances bound to one credential */
    async listInstances(
      credentialId: number,
      params: { q?: string; page?: number; size?: number } = {},
    ): Promise<InstanceRegistryPage> {
      const sp = new URLSearchParams()
      if (params.q) sp.set('q', params.q)
      sp.set('page', String(params.page ?? 0))
      sp.set('size', String(params.size ?? 100))
      return readJson<InstanceRegistryPage>(
        await apiFetch(`${base}/${credentialId}/instances?${sp.toString()}`),
      )
    },

    /** Renames an instance; names are unique per owner. */
    async rename(
      credentialId: number,
      instanceId: string,
      displayName: string,
    ): Promise<InstanceRegistryItem> {
      return readJson<InstanceRegistryItem>(
        await apiFetch(
          `${base}/${credentialId}/instances/${encodeURIComponent(instanceId)}/rename`,
          jsonBody({ displayName }),
        ),
      )
    },

    /** Removes an instance and releases its slot; V may bind again with the same UUID. */
    async remove(credentialId: number, instanceId: string): Promise<void> {
      return readVoid(
        await apiFetch(
          `${base}/${credentialId}/instances/${encodeURIComponent(instanceId)}/remove`,
          { method: 'POST' },
        ),
      )
    },
  }
}

const adminCredentialApi = credentialApi('/api/admin/instance-credentials', false)
const myCredentialApi = credentialApi('/api/ui/instance-credentials', true)

/** Admin console — list every credential. */
export const instanceListCredentials = adminCredentialApi.list
/** Admin console — issue for an explicit owner. */
export const instanceIssueCredential = adminCredentialApi.issue
/** Admin console — revoke any credential. */
export const instanceRevokeCredential = adminCredentialApi.revoke
/** Admin console — list instances under any credential. */
export const instanceListInstances = adminCredentialApi.listInstances
/** Admin console — rename any instance. */
export const instanceRename = adminCredentialApi.rename
/** Admin console — remove any instance. */
export const instanceRemove = adminCredentialApi.remove

/** Signed-in user — list only their own credentials. */
export const myInstanceListCredentials = myCredentialApi.list
/** Signed-in user — issue a key owned by the current session. */
export const myInstanceIssueCredential = myCredentialApi.issue
/** Signed-in user — revoke one of their own keys. */
export const myInstanceRevokeCredential = myCredentialApi.revoke
/** Signed-in user — list instances under one of their own keys. */
export const myInstanceListInstances = myCredentialApi.listInstances
/** Signed-in user — rename one of their own instances. */
export const myInstanceRename = myCredentialApi.rename
/** Signed-in user — remove one of their own instances. */
export const myInstanceRemove = myCredentialApi.remove

/**
 * Dispatches an RPC command to one of the caller's instances (HTTP 202).
 *
 * @returns the command id used to correlate the result frame on the browser stream
 */
export async function myInstanceCommand(
  instanceId: string,
  method: string,
  params: Record<string, unknown> = {},
): Promise<string> {
  const result = await readJson<{ commandId: string }>(
    await apiFetch('/api/ui/commands', jsonBody({ instanceId, method, params })),
  )
  return result.commandId
}

/** @returns the same-origin browser SSE URL; EventSource carries the OIDC session cookie. */
export function myInstanceStreamUrl(instanceId: string): string {
  return `/api/ui/stream?instanceId=${encodeURIComponent(instanceId)}`
}

/**
 * Latest telemetry frame reported by V.
 *
 * <p>Every field is optional: the plugin owns this schema, and NitroWater only relays it. The ones
 * listed here are the ones the console renders; anything else stays reachable through the index
 * signature.</p>
 */
export interface InstanceLiveStatus {
  onlinePlayers?: number
  servers?: number
  declaredServers?: number
  channels?: number
  broadcasts?: number
  state?: string
  [key: string]: unknown
}

/**
 * One registry row joined with the in-memory session state.
 *
 * <p>Unlike {@link InstanceRegistryItem} this is not scoped to a credential, so it carries `keyId`
 * instead of a credential id: a rename or removal still needs the credential id, which the console
 * resolves through the credential list.</p>
 */
export interface InstanceOverviewItem {
  instanceId: string
  displayName: string
  keyId: string
  ownerUid: number | null
  bootId: string | null
  lastSeenAt: string | null
  /** A V command stream is open right now. */
  online: boolean
  /** Browsers currently watching this instance. */
  viewers: number
  status: InstanceLiveStatus | null
}

/**
 * @param q optional substring filter on display name / instance id / boot id
 * @returns every live instance the caller may see, newest heartbeat first
 */
export async function myInstanceListOverview(q = ''): Promise<InstanceOverviewItem[]> {
  const sp = new URLSearchParams()
  if (q) sp.set('q', q)
  const query = sp.toString()
  return readJson<InstanceOverviewItem[]>(
    await apiFetch(`/api/ui/instances${query ? `?${query}` : ''}`),
  )
}

/** Deployment-wide instance counters; "active" is a heartbeat-based signal. */
export interface InstanceOpsSummary {
  integrationEnabled: boolean
  days: number
  credentials: number
  activeCredentials: number
  revokedCredentials: number
  instances: number
  liveInstances: number
  activeInstances: number
  activeUsers: number
  commands: number
  okCommands: number
  errorCommands: number
  timeoutCommands: number
}

/** One owner in the active-user report; mirrored display names may be absent. */
export interface InstanceActiveUserRow {
  uid: number
  username: string | null
  nickname: string | null
  instanceCount: number
  lastSeenAt: string | null
}

/** @returns platform-wide instance counters for the given window (days) */
export async function fetchInstanceOpsSummary(days = 7): Promise<InstanceOpsSummary> {
  return readJson<InstanceOpsSummary>(
    await apiFetch(`/api/admin/instance-ops/summary?days=${days}`),
  )
}

/** @returns one page of owners whose instances reported inside the window */
export async function fetchInstanceActiveUsers(
  days: number,
  q: string,
  page: number,
  size: number,
): Promise<Page<InstanceActiveUserRow>> {
  const sp = new URLSearchParams()
  sp.set('days', String(days))
  if (q) sp.set('q', q)
  sp.set('page', String(page))
  sp.set('size', String(size))
  return readJson<Page<InstanceActiveUserRow>>(
    await apiFetch(`/api/admin/instance-ops/active-users?${sp.toString()}`),
  )
}
