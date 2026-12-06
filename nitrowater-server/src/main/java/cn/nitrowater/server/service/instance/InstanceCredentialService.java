package cn.nitrowater.server.service.instance;

import cn.nitrowater.server.infra.entity.InstanceCredential;
import cn.nitrowater.server.infra.enums.InstanceCredentialStatus;
import cn.nitrowater.server.infra.enums.InstanceScope;
import cn.nitrowater.server.infra.exception.InstanceException;
import cn.nitrowater.server.infra.repository.InstanceCredentialRepository;
import cn.nitrowater.server.infra.repository.InstanceRegistryRepository;
import cn.nitrowater.server.infra.specification.InstanceCredentialSpec;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lifecycle of user-level VeloChatX api-keys: issue, verify and revoke.
 *
 * <p>The plaintext key is generated here, shown to the admin exactly once and never persisted —
 * only its SHA-256 hash is stored, and verification is an indexed exact lookup by that hash. A key
 * fixes the owner but no instance id; instances bind themselves on first heartbeat (see
 * {@link InstanceRegistryService}).</p>
 */
@Service
public class InstanceCredentialService {

    private static final String KEY_PREFIX_TEXT = "nw_";
    private static final int KEY_RANDOM_BYTES = 32;
    private static final int MAX_PAGE_SIZE = 100;

    private static final long LAST_USED_WRITE_INTERVAL_MS = 60_000L;

    private final InstanceCredentialRepository credentials;
    private final InstanceRegistryRepository registry;
    private final SecureRandom random = new SecureRandom();
    /** Throttles the bookkeeping write so a 30s heartbeat does not mean a DB update every 30s. */
    private final ConcurrentHashMap<Long, Instant> lastUsedWrites = new ConcurrentHashMap<>();

    public InstanceCredentialService(InstanceCredentialRepository credentials,
            InstanceRegistryRepository registry) {
        this.credentials = credentials;
        this.registry = registry;
    }

    /**
     * Issues a new user-level api-key. The returned plaintext is the only time the full key exists.
     *
     * @param remark    optional admin note
     * @param ownerUid  logical owner (account uid), may be {@code null}
     * @param scopes    granted scopes; defaults to all when empty
     * @return the saved credential together with the one-time plaintext key
     */
    @Transactional
    public IssuedCredential issue(String remark, Long ownerUid, Set<InstanceScope> scopes) {
        String raw = generateRawKey();
        Set<InstanceScope> granted = (scopes == null || scopes.isEmpty())
                ? Set.of(InstanceScope.values())
                : scopes;

        InstanceCredential credential = new InstanceCredential();
        credential.setKeyId(generateKid());
        credential.setKeyHash(sha256Hex(raw));
        credential.setKeyPrefix(prefixOf(raw));
        credential.setKeyLast4(last4Of(raw));
        credential.setScopes(InstanceScope.serialize(granted));
        credential.setOwnerUid(ownerUid);
        credential.setRemark(remark);
        credential.setCreatedAt(Instant.now());
        InstanceCredential saved = credentials.save(credential);
        return new IssuedCredential(saved, raw);
    }

    /**
     * Verifies a presented raw key. Revoked keys are rejected; rotated keys stay valid during the
     * grace window (command execution is gated separately by scope).
     *
     * @param rawKey full plaintext key (without surrounding {@code Bearer })
     * @return the credential when the key is known and not revoked
     */
    @Transactional(readOnly = true)
    public Optional<InstanceCredential> verify(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            return Optional.empty();
        }
        byte[] computed = sha256(rawKey);
        String hash = HexFormat.of().formatHex(computed);
        return credentials.findByKeyHash(hash)
                .filter(credential -> credential.getStatus() != InstanceCredentialStatus.REVOKED)
                .filter(credential -> MessageDigest.isEqual(
                        computed, HexFormat.of().parseHex(credential.getKeyHash())));
    }

    /**
     * Revokes a credential. Revocation is immediate for command execution and takes effect on the
     * next heartbeat for reporting (the api-key cache is invalidated with the status change).
     *
     * <p>The key's live instances are retired with it. Identity is {@code (key_id, instance_id)},
     * so a rotated key would otherwise leave the old rows behind and the same V UUID would look
     * bound to two keys — every admin lookup then answers {@code 409 instance_conflict} and the
     * console can neither open a viewer stream nor dispatch a command.</p>
     *
     * @param id credential primary key
     * @return the updated credential
     */
    @Transactional
    public InstanceCredential revoke(Long id) {
        InstanceCredential credential = require(id);
        credential.setStatus(InstanceCredentialStatus.REVOKED);
        credential.setRevokedAt(Instant.now());
        InstanceCredential saved = credentials.save(credential);
        retireInstances(saved.getKeyId());
        return saved;
    }

    /**
     * Soft-deletes every live instance bound to a key, releasing its slot while keeping history.
     *
     * @param keyId credential kid
     */
    private void retireInstances(String keyId) {
        var live = registry.findByKeyIdAndRemovedAtIsNullOrderByLastSeenAtDesc(keyId);
        if (live.isEmpty()) {
            return;
        }
        Instant now = Instant.now();
        live.forEach(row -> row.setRemovedAt(now));
        registry.saveAll(live);
    }

    /**
     * @param keyword optional kid / prefix / remark substring
     * @param status  optional lifecycle filter
     * @param page    zero-based page index
     * @param size    page size
     * @return one page of credentials (never exposing the key hash or plaintext)
     */
    @Transactional(readOnly = true)
    public Page<InstanceCredential> list(String keyword, InstanceCredentialStatus status, int page, int size) {
        Sort sort = Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by("id"));
        PageRequest pageable = PageRequest.of(Math.max(0, page), Math.min(MAX_PAGE_SIZE, Math.max(1, size)), sort);
        return credentials.findAll(InstanceCredentialSpec.of(status, keyword), pageable);
    }

    /**
     * Self-service counterpart of {@link #list(String, InstanceCredentialStatus, int, int)}: the
     * owner filter is mandatory so a caller can never enumerate somebody else's credentials.
     *
     * <p>Revoked keys are hidden unless {@code status} is {@link InstanceCredentialStatus#REVOKED}
     * (or another explicit value): destroying a key removes it from the user's default view.</p>
     *
     * @param ownerUid logical owner uid from the browser session
     * @param keyword  optional kid / prefix / remark substring
     * @param status   optional lifecycle filter; {@code null} hides revoked keys
     * @param page     zero-based page index
     * @param size     page size
     * @return one page of the caller's credentials
     */
    @Transactional(readOnly = true)
    public Page<InstanceCredential> listByOwner(Long ownerUid, String keyword, InstanceCredentialStatus status,
            int page, int size) {
        Objects.requireNonNull(ownerUid, "ownerUid is required for a self-service listing");
        Sort sort = Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by("id"));
        PageRequest pageable = PageRequest.of(Math.max(0, page), Math.min(MAX_PAGE_SIZE, Math.max(1, size)), sort);
        return credentials.findAll(InstanceCredentialSpec.ownerOf(ownerUid, status, keyword), pageable);
    }

    /**
     * Records a successful authentication on the credential. The write is throttled to one per
     * minute per key: heartbeats are frequent, but {@code last_used_at} is an admin-facing hint.
     *
     * @param id credential primary key
     */
    @Transactional
    public void markUsed(Long id) {
        if (id == null) {
            return;
        }
        Instant now = Instant.now();
        Instant previous = lastUsedWrites.putIfAbsent(id, now);
        if (previous == null) {
            touch(id, now);
            return;
        }
        if (Duration.between(previous, now).toMillis() >= LAST_USED_WRITE_INTERVAL_MS
                && lastUsedWrites.replace(id, previous, now)) {
            touch(id, now);
        }
    }

    /** @return the credential addressed by its stable kid */
    @Transactional(readOnly = true)
    public InstanceCredential requireByKeyId(String keyId) {
        return credentials.findByKeyId(keyId)
                .orElseThrow(() -> InstanceException.notFound("Instance credential not found: " + keyId));
    }

    private void touch(Long id, Instant at) {
        credentials.findById(id).ifPresent(credential -> {
            credential.setLastUsedAt(at);
            credentials.save(credential);
        });
    }

    /**
     * @param id credential primary key
     * @return the credential
     * @throws InstanceException when not found
     */
    @Transactional(readOnly = true)
    public InstanceCredential require(Long id) {
        return credentials.findById(id)
                .orElseThrow(() -> InstanceException.notFound("Instance credential not found: " + id));
    }

    /**
     * Loads a credential for a self-service action, rejecting rows owned by somebody else.
     *
     * <p>A foreign id is reported as not-found rather than forbidden: otherwise the endpoint would
     * confirm that another user's credential exists.</p>
     *
     * @param id       credential primary key
     * @param ownerUid uid of the signed-in caller
     * @return the caller's credential
     * @throws InstanceException when missing or owned by another account
     */
    @Transactional(readOnly = true)
    public InstanceCredential requireOwned(Long id, Long ownerUid) {
        InstanceCredential credential = require(id);
        if (!Objects.equals(credential.getOwnerUid(), ownerUid)) {
            throw InstanceException.notFound("Instance credential not found: " + id);
        }
        return credential;
    }

    /** @return {@code nw_} + 32 random bytes encoded as unpadded base64url (43 chars) */
    private String generateRawKey() {
        byte[] bytes = new byte[KEY_RANDOM_BYTES];
        random.nextBytes(bytes);
        return KEY_PREFIX_TEXT + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** @return a unique display id (kid) for the credential */
    private String generateKid() {
        String kid;
        do {
            kid = "kid_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        } while (credentials.existsByKeyId(kid));
        return kid;
    }

    private static String prefixOf(String raw) {
        String body = raw.substring(KEY_PREFIX_TEXT.length());
        return KEY_PREFIX_TEXT + body.substring(0, 4);
    }

    private static String last4Of(String raw) {
        return raw.substring(raw.length() - 4);
    }

    private static String sha256Hex(String value) {
        return HexFormat.of().formatHex(sha256(value));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 not available", ex);
        }
    }

    /**
     * The one-time result of a credential issuance.
     *
     * @param credential saved row (hash only)
     * @param rawKey     plaintext key, returned to the admin once and never stored
     */
    public record IssuedCredential(InstanceCredential credential, String rawKey) {
    }
}
