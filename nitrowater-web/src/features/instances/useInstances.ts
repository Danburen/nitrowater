/**
 * Shared state for the instance console (`/my-instances`).
 *
 * <p>The console renders three routes inside one shell, so this state lives at module scope:
 * switching tabs must not refetch, and a mutation in one panel (issue / revoke / rename / remove)
 * is immediately visible in the others. Keys keep their server-side paging; instances come from
 * `/api/ui/instances`, which joins the live in-memory session state, so the list itself needs no
 * SSE — the terminal owns the only stream.</p>
 *
 * <p>Loaders are guarded by the in-flight promise rather than a boolean: a panel that mounts while
 * the shell is still fetching must wait for that fetch, not return an empty list.</p>
 */
import { computed, reactive, ref } from 'vue'
import {
  myInstanceListCredentials,
  myInstanceListOverview,
  type InstanceCredential,
  type InstanceCredentialStatus,
  type InstanceOverviewItem,
} from '../../api/instance'

/** Server-side key paging; `page` is zero-based (the API contract). */
export const keyQuery = reactive({
  q: '',
  status: '' as '' | InstanceCredentialStatus,
  page: 0,
  size: 20,
})

export const credentials = ref<InstanceCredential[]>([])
export const credentialsTotal = ref(0)
export const credentialsPages = ref(1)
export const credentialsLoading = ref(false)

/**
 * Every key, unfiltered and unpaged.
 *
 * <p>The key table keeps the user's filters, so it cannot answer "which credential id owns this
 * `keyId`" after a search. The machine panel and the terminal need that mapping regardless, hence
 * a second, filter-free index loaded once per page visit.</p>
 */
export const credentialIndex = ref<InstanceCredential[]>([])

export const instances = ref<InstanceOverviewItem[]>([])
export const instancesLoading = ref(false)

/** Last load failure, kept here so a panel that mounted mid-flight can still show it. */
export const loadError = ref('')

let credentialsTask: Promise<void> | null = null
let credentialIndexTask: Promise<void> | null = null
let instancesTask: Promise<void> | null = null
let credentialsLoaded = false
let credentialIndexLoaded = false
let instancesLoaded = false

/** @param keyId credential kid @returns the numeric id rename / remove endpoints need */
export const credentialIdByKeyId = computed<Map<string, number>>(() => {
  const map = new Map<string, number>()
  for (const row of credentialIndex.value) map.set(row.keyId, row.id)
  return map
})

/** Instances grouped by their owning credential, for the key list's count column. */
export const instancesByKeyId = computed<Map<string, InstanceOverviewItem[]>>(() => {
  const map = new Map<string, InstanceOverviewItem[]>()
  for (const row of instances.value) {
    const bucket = map.get(row.keyId)
    if (bucket) bucket.push(row)
    else map.set(row.keyId, [row])
  }
  return map
})

export const onlineInstances = computed(() => instances.value.filter((row) => row.online))

function message(cause: unknown): string {
  return cause instanceof Error ? cause.message : String(cause)
}

/**
 * Fetches one page of keys, stepping back when the requested page disappeared.
 *
 * <p>Deleting the last row of the last page leaves the pager pointing past the end; retrying with
 * the new last page is cheaper than asking the user to click "previous".</p>
 */
async function fetchCredentialPage(): Promise<void> {
  for (let attempt = 0; attempt < 3; attempt += 1) {
    const page = await myInstanceListCredentials({
      q: keyQuery.q || undefined,
      status: keyQuery.status || undefined,
      page: keyQuery.page,
      size: keyQuery.size,
    })
    credentials.value = page.content
    credentialsTotal.value = page.page.totalElements
    credentialsPages.value = Math.max(1, page.page.totalPages)
    const pastEnd = page.content.length === 0
      && page.page.number > 0
      && page.page.number >= page.page.totalPages
    if (!pastEnd) return
    keyQuery.page = Math.max(page.page.totalPages - 1, 0)
  }
}

/** Walks every page of keys so `credentialIdByKeyId` is complete, not just the visible page. */
async function fetchCredentialIndex(): Promise<void> {
  const size = 100
  const collected: InstanceCredential[] = []
  for (let page = 0; page < 20; page += 1) {
    const result = await myInstanceListCredentials({ page, size })
    collected.push(...result.content)
    if (page + 1 >= result.page.totalPages) break
  }
  credentialIndex.value = collected
}

/**
 * Loads one page of the caller's keys.
 *
 * @param force re-fetch even when the page is already in memory
 */
export function loadCredentials(force = false): Promise<void> {
  if (credentialsTask) return credentialsTask
  if (credentialsLoaded && !force) return Promise.resolve()
  credentialsLoading.value = true
  loadError.value = ''
  credentialsTask = fetchCredentialPage()
    .then(() => {
      credentialsLoaded = true
    })
    .catch((cause: unknown) => {
      loadError.value = message(cause)
    })
    .finally(() => {
      credentialsLoading.value = false
      credentialsTask = null
    })
  return credentialsTask
}

/**
 * Loads the unpaged key index used for `keyId → credential id` lookups.
 *
 * @param force re-fetch even when the index is already in memory
 */
export function loadCredentialIndex(force = false): Promise<void> {
  if (credentialIndexTask) return credentialIndexTask
  if (credentialIndexLoaded && !force) return Promise.resolve()
  credentialIndexTask = fetchCredentialIndex()
    .then(() => {
      credentialIndexLoaded = true
    })
    .catch((cause: unknown) => {
      loadError.value = message(cause)
    })
    .finally(() => {
      credentialIndexTask = null
    })
  return credentialIndexTask
}

/**
 * Loads every live instance the caller may see (registry metadata plus live state).
 *
 * @param force re-fetch even when the list is already in memory
 */
export function loadInstances(force = false): Promise<void> {
  if (instancesTask) return instancesTask
  if (instancesLoaded && !force) return Promise.resolve()
  instancesLoading.value = true
  loadError.value = ''
  instancesTask = myInstanceListOverview()
    .then((rows) => {
      instances.value = rows
      instancesLoaded = true
    })
    .catch((cause: unknown) => {
      loadError.value = message(cause)
    })
    .finally(() => {
      instancesLoading.value = false
      instancesTask = null
    })
  return instancesTask
}

/** @param keyId credential kid @returns its numeric id, or `null` when the index is not loaded */
export function credentialIdOf(keyId: string): number | null {
  return credentialIdByKeyId.value.get(keyId) ?? null
}

/** Clears the key filters and returns to the first page. */
export function resetKeyQuery(): void {
  keyQuery.q = ''
  keyQuery.status = ''
  keyQuery.page = 0
}
