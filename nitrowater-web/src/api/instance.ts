/**
 * Client for VeloChatX instance credentials, the instance registry and the read-only status query.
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
export type InstanceCredentialStatus = 'ACTIVE' | 'REVOKED'

/** Masked credential row (never includes the key hash or plaintext). */
export interface InstanceCredential {
  id: number
  keyId: string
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

/** Minimal read-only status snapshot returned by VeloChatX on demand. */
export interface InstanceStatus {
  state?: string
  onlinePlayers?: number
  pluginVersion?: string
  proxyVersion?: string
  [key: string]: unknown
}

/**
 * One registry row joined with the live connection signal.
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
        ? { remark: payload.remark ?? null }
        : { remark: payload.remark ?? null, ownerUid: payload.ownerUid ?? null }
      return readJson<InstanceIssueResult>(
        await apiFetch(base, jsonBody(body)),
      )
    },

    /** Revokes a key immediately. */
    async revoke(id: number): Promise<void> {
      return readVoid(await apiFetch(`${base}/${id}/revoke`, { method: 'POST' }))
    },

    /** Renames a key by updating its note; blank clears the note. */
    async renameCredential(id: number, remark: string | null): Promise<InstanceCredential> {
      return readJson<InstanceCredential>(
        await apiFetch(`${base}/${id}/rename`, jsonBody({ remark })),
      )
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
    async renameInstance(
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
/** Admin console — rename any credential. */
export const instanceRenameCredential = adminCredentialApi.renameCredential
/** Admin console — list instances under any credential. */
export const instanceListInstances = adminCredentialApi.listInstances
/** Admin console — rename any instance. */
export const instanceRename = adminCredentialApi.renameInstance
/** Admin console — remove any instance. */
export const instanceRemove = adminCredentialApi.remove

/** Signed-in user — list only their own credentials. */
export const myInstanceListCredentials = myCredentialApi.list
/** Signed-in user — issue a key owned by the current session. */
export const myInstanceIssueCredential = myCredentialApi.issue
/** Signed-in user — revoke one of their own keys. */
export const myInstanceRevokeCredential = myCredentialApi.revoke
/** Signed-in user — rename one of their own keys. */
export const myInstanceRenameCredential = myCredentialApi.renameCredential
/** Signed-in user — list instances under one of their own keys. */
export const myInstanceListInstances = myCredentialApi.listInstances
/** Signed-in user — rename one of their own instances. */
export const myInstanceRename = myCredentialApi.renameInstance
/** Signed-in user — remove one of their own instances. */
export const myInstanceRemove = myCredentialApi.remove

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

/**
 * On-demand read-only status query against one visible instance.
 *
 * @param instanceId V-generated UUID
 * @returns V's minimal status snapshot (state, onlinePlayers, pluginVersion, proxyVersion)
 */
export async function myInstanceStatus(instanceId: string): Promise<InstanceStatus> {
  return readJson<InstanceStatus>(
    await apiFetch(`/api/ui/instances/${encodeURIComponent(instanceId)}/status`),
  )
}
