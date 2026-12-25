package cn.nitrowater.core.application.auth.impl;

import cn.nitrowater.core.infrastructure.domain.user.AccountStatus;
import cn.nitrowater.core.infrastructure.domain.user.User;
import cn.nitrowater.core.infrastructure.domain.user.UserDatum;
import cn.nitrowater.core.infrastructure.domain.user.UserType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import cn.nitrowater.lib.api.AuthCode;
import cn.nitrowater.lib.api.BaseResponseCode;
import cn.nitrowater.lib.common.exceptions.AuthException;
import cn.nitrowater.lib.utils.StringUtil;
import cn.nitrowater.lib.utils.UidGenerator;
import cn.nitrowater.lib.utils.codec.HashUtil;
import cn.nitrowater.core.api.auth.VerifyChannel;
import cn.nitrowater.core.api.auth.VerifyScene;
import cn.nitrowater.core.api.req.auth.RegisterRequest;
import cn.nitrowater.core.api.req.auth.VerifyCodeDto;
import cn.nitrowater.core.infrastructure.domain.EncryptionDataKey;
import cn.nitrowater.core.exception.BizException;
import cn.nitrowater.core.exception.UserNameAlreadyExistException;
import cn.nitrowater.core.infrastructure.persistence.user.UserDatumRepo;
import cn.nitrowater.core.infrastructure.persistence.user.UserRepository;
import cn.nitrowater.core.infrastructure.security.EncryptedKeyService;
import cn.nitrowater.core.infrastructure.security.EncryptionHelper;
import cn.nitrowater.core.application.auth.AuthIdentifierUtil;
import cn.nitrowater.core.application.auth.RegisterService;
import cn.nitrowater.core.application.auth.code.VerificationService;

@Slf4j
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class RegisterServiceImpl implements RegisterService {
    private final UserRepository userRepo;
    private final UserDatumRepo userDatumRepo;
    private final EncryptedKeyService encryptedKeyService;
    private final UidGenerator uidGenerator;

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final VerificationService verificationService;

    @Transactional
    @Override
    public User register(RegisterRequest body, String codeKey) {
        // Email is the primary account identifier. The DTO already enforces presence and shape;
        // normalize here and keep the channel fixed so a phone/SMS proof can never register.
        String email = AuthIdentifierUtil.normalizeEmail(body.getEmail());
        if (!AuthIdentifierUtil.isEmail(email)) {
            throw new BizException(BaseResponseCode.EMAIL_ADDRESS_EMPTY_OR_INVALID);
        }
        VerifyChannel channel = VerifyChannel.EMAIL;

        EncryptionDataKey hmacKey = encryptedKeyService.getUserDatumHmacKey();
        String hmacSecret = hmacKey.getEncryptedKey();
        String targetHash = HashUtil.toSha256HmacString(email, hmacSecret);

        userRepo.findByUsername(body.getUsername()).ifPresent(_ -> {
            throw new UserNameAlreadyExistException();
        });

        // Uniqueness first: a taken email should fail precisely, before a valid code is consumed.
        // The unique index on email_hash remains the final race-safe guard.
        userDatumRepo.findByEmailHash(targetHash).ifPresent(
                _ -> {
                    throw new BizException(BaseResponseCode.EMAIL_ALREADY_USED);
                }
        );

        // Proof: the cookie selected by the controller belongs to this email target.
        VerifyCodeDto verify = body.getVerify();
        String proofTarget = verify == null ? null : AuthIdentifierUtil.normalizeEmail(verify.getTarget());
        if (verify == null || verify.getChannel() != channel || !email.equals(proofTarget)) {
            throw new AuthException(AuthCode.REAUTHORIZATION_REQUIRED);
        }
        verificationService.verifyCode(email, VerifyScene.REGISTER, channel, codeKey, verify.getCode());

        // Encrypt the proven target and the optional password.
        EncryptionDataKey aesKey = encryptedKeyService.getAesKey();
        String encryptedTarget = EncryptionHelper.encryptField(email, aesKey);
        String password = body.getPassword();

        User user = new User();
        user.setUsername(body.getUsername());
        if (StringUtil.isNotBlank(password)) {
            user.setPasswordHash(encoder.encode(password));
        }
        user.setUid(uidGenerator.generateUid());
        user.setAccountStatus(AccountStatus.ACTIVE);
        user.setUserType(UserType.COMMON);
        UserDatum ud = new UserDatum();
        ud.setUser(user);
        ud.setUid(user.getUid());
        ud.setEncryptionKeyId(aesKey.getKeyId());
        ud.setEmailEncrypted(encryptedTarget);
        ud.setEmailHash(targetHash);
        ud.setEmailVerified(true);
        ud.setPhoneVerified(false);

        // TODO(SSO): UserProfile/UserCounter/UserPreference/UserSetting bootstrap cut — business tables not migrated
        user.setUserDatum(ud);
        userRepo.save(user);
        // TODO(SSO): stats recording / audit logging cut — business services not migrated
        return user;
    }

    @Transactional
    @Override
    public User autoRegister(String target, VerifyChannel channel, VerifyScene scene, String codeKey, String code, String deviceFp) {
        if (channel == null) {
            throw new BizException(BaseResponseCode.CHANNEL_NOT_SUPPORT);
        }
        EncryptionDataKey hmacKey = encryptedKeyService.getUserDatumHmacKey();
        String normalized = channel == VerifyChannel.EMAIL
                ? AuthIdentifierUtil.normalizeEmail(target)
                : AuthIdentifierUtil.normalizePhone(target);
        String targetHash = HashUtil.toSha256HmacString(normalized, hmacKey.getEncryptedKey());

        verificationService.verifyCode(normalized, scene, channel, codeKey, code);

        if (channel == VerifyChannel.SMS) {
            userDatumRepo.findByPhoneHash(targetHash).ifPresent(
                    _ -> { throw new BizException(BaseResponseCode.PHONE_NUMBER_ALREADY_USED); }
            );
        } else {
            userDatumRepo.findByEmailHash(targetHash).ifPresent(
                    _ -> { throw new BizException(BaseResponseCode.EMAIL_ALREADY_USED); }
            );
        }

        String username;
        int suffix = 0;
        do {
            String shortHash = targetHash.substring(0, 8);
            String suffixStr = suffix > 0 ? String.valueOf(suffix) : "";
            username = "u_" + shortHash + suffixStr;
            suffix++;
        } while (userRepo.findByUsername(username).isPresent());

        EncryptionDataKey aesKey = encryptedKeyService.getAesKey();
        String encryptedTarget = EncryptionHelper.encryptField(normalized, aesKey);

        User user = new User();
        user.setUsername(username);
        user.setUid(uidGenerator.generateUid());
        user.setAccountStatus(AccountStatus.ACTIVE);

        UserDatum ud = new UserDatum();
        ud.setUser(user);
        ud.setUid(user.getUid());
        ud.setEncryptionKeyId(aesKey.getKeyId());

        if (channel == VerifyChannel.SMS) {
            ud.setPhoneEncrypted(encryptedTarget);
            ud.setPhoneHash(targetHash);
            ud.setPhoneVerified(true);
            ud.setEmailVerified(false);
        } else {
            ud.setEmailEncrypted(encryptedTarget);
            ud.setEmailHash(targetHash);
            ud.setEmailVerified(true);
            ud.setEmailExpireAt(null);
            ud.setPhoneVerified(false);
        }

        // TODO(SSO): UserProfile/UserCounter/UserPreference/UserSetting bootstrap cut — business tables not migrated
        user.setUserDatum(ud);
        userRepo.save(user);
        // TODO(SSO): stats recording / audit logging cut — business services not migrated
        return user;
    }
}
