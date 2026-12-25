package cn.nitrowater.core.application.account.impl;

import cn.nitrowater.core.api.auth.VerifyChannel;
import cn.nitrowater.core.api.auth.VerifyScene;
import cn.nitrowater.core.api.resp.auth.CodeResult;
import cn.nitrowater.core.application.auth.SingleUseTokenService;
import cn.nitrowater.core.application.auth.code.VerificationService;
import cn.nitrowater.core.application.user.UserCoreService;
import cn.nitrowater.core.application.user.UserDatumCoreService;
import cn.nitrowater.core.exception.BizException;
import cn.nitrowater.core.infrastructure.domain.user.UserDatum;
import cn.nitrowater.core.infrastructure.RedisHelperHolder;
import cn.nitrowater.core.infrastructure.persistence.user.UserDatumRepo;
import cn.nitrowater.core.infrastructure.persistence.user.UserRepository;
import cn.nitrowater.lib.api.BaseResponseCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Verifies contact changes stay pending in Redis until the new target proves ownership. */
@ExtendWith(MockitoExtension.class)
class AccountCoreServiceImplTest {

    @Mock private UserRepository userRepository;
    @Mock private UserDatumRepo userDatumRepo;
    @Mock private UserCoreService userCoreService;
    @Mock private UserDatumCoreService userDatumCoreService;
    @Mock private VerificationService verificationService;
    @Mock private RedisHelperHolder redisHelperHolder;
    @Mock private SingleUseTokenService singleUseTokenService;
    @Mock private ApplicationEventPublisher eventPublisher;
    @InjectMocks private AccountCoreServiceImpl service;

    @Test
    void changingEmailStoresThePendingTargetUntilVerified() {
        String email = "new@example.com";
        when(verificationService.sendCodeForAuthenticated(
                email, VerifyChannel.EMAIL, VerifyScene.ACTIVATE))
                .thenReturn(CodeResult.success(email, VerifyChannel.EMAIL).withKey("verify-1"));

        service.changeEmail(7L, " New@Example.com ", null);

        verify(userDatumCoreService).validateEmailAvailable(7L, email);
        verify(redisHelperHolder).set(
                "op:verify:context:contact:email:7:verify-1",
                "change|" + email, Duration.ofMinutes(30));
        verify(userDatumCoreService, never()).saveNewEmail(anyLong(), any(), eq(false));
    }

    @Test
    void verifyingEmailAppliesThePendingTargetAndDeletesTheContext() {
        String key = "op:verify:context:contact:email:7:verify-1";
        when(redisHelperHolder.getValue(key)).thenReturn("change|new@example.com");

        service.verifyChangeEmail("verify-1", "123456", 7L, null);

        verify(verificationService).verifyCode(
                "new@example.com", VerifyScene.ACTIVATE, VerifyChannel.EMAIL, "verify-1", "123456");
        verify(userDatumCoreService).saveNewEmail(7L, "new@example.com", true);
        verify(redisHelperHolder).del(key);
    }

    @Test
    void activatingAnExistingEmailMarksItVerifiedWithoutRebinding() {
        UserDatum datum = new UserDatum();
        datum.setEmailEncrypted("ciphertext");
        datum.setEmailVerified(false);
        when(userDatumCoreService.getRawEmail(7L)).thenReturn("old@example.com");
        when(userDatumCoreService.getUserDatum(7L)).thenReturn(datum);
        when(verificationService.sendCodeForAuthenticated(
                "old@example.com", VerifyChannel.EMAIL, VerifyScene.ACTIVATE))
                .thenReturn(CodeResult.success("old@example.com", VerifyChannel.EMAIL).withKey("verify-2"));
        String key = "op:verify:context:contact:email:7:verify-2";
        when(redisHelperHolder.getValue(key)).thenReturn("activate|old@example.com");

        service.activateEmail(7L, null, null);
        service.verifyChangeEmail("verify-2", "123456", 7L, null);

        verify(userDatumCoreService).markEmailVerified(7L);
        verify(userDatumCoreService, never()).saveNewEmail(7L, "old@example.com", true);
    }

    @Test
    void initialEmailBindingSendsCodeWithoutReAuth() {
        String email = "first@example.com";
        UserDatum datum = new UserDatum();
        datum.setEmailVerified(false);
        when(userDatumCoreService.getUserDatum(7L)).thenReturn(datum);
        when(userDatumCoreService.getRawEmail(7L)).thenReturn(null);
        when(verificationService.sendCodeForAuthenticated(
                email, VerifyChannel.EMAIL, VerifyScene.ACTIVATE))
                .thenReturn(CodeResult.success(email, VerifyChannel.EMAIL).withKey("verify-bind"));

        service.bindInitialEmail(7L, " First@Example.com ", null);

        verify(userDatumCoreService).validateEmailAvailable(7L, email);
        verify(redisHelperHolder).set(
                "op:verify:context:contact:email:7:verify-bind",
                "change|" + email, Duration.ofMinutes(30));
    }

    @Test
    void initialEmailBindingRejectsAnAlreadyVerifiedEmail() {
        UserDatum datum = new UserDatum();
        datum.setEmailVerified(true);
        when(userDatumCoreService.getUserDatum(7L)).thenReturn(datum);

        BizException error = assertThrows(BizException.class,
                () -> service.bindInitialEmail(7L, "first@example.com", null));

        assertEquals(BaseResponseCode.EMAIL_ALREADY_VERIFIED.getCode(), error.getErrorCode());
        verifyNoInteractions(verificationService);
    }

    @Test
    void primaryVerifiedEmailCannotBeUnbound() {
        UserDatum datum = new UserDatum();
        datum.setEmailVerified(true);
        when(userDatumCoreService.getRawEmail(7L)).thenReturn("primary@example.com");
        when(userDatumCoreService.getUserDatum(7L)).thenReturn(datum);

        BizException error = assertThrows(BizException.class,
                () -> service.unbindEmail(7L, null, null));

        assertEquals(BaseResponseCode.EMAIL_UNBIND_FORBIDDEN.getCode(), error.getErrorCode());
        verify(userDatumRepo, never()).save(any());
    }

    @Test
    void phoneUnbindRequiresAVerifiedPrimaryEmail() {
        UserDatum datum = new UserDatum();
        datum.setEmailVerified(false);
        when(userDatumCoreService.getUserDatum(7L)).thenReturn(datum);

        BizException error = assertThrows(BizException.class,
                () -> service.unbindPhone(7L, null, null));

        assertEquals(BaseResponseCode.EMAIL_NOT_VERIFIED.getCode(), error.getErrorCode());
        verify(userDatumRepo, never()).save(any());
    }

    @Test
    void phoneCanBeUnboundOnceEmailIsVerified() {
        UserDatum datum = new UserDatum();
        datum.setEmailVerified(true);
        datum.setPhoneVerified(true);
        datum.setPhoneEncrypted("phone-cipher");
        datum.setPhoneHash("phone-hash");
        when(userDatumCoreService.getUserDatum(7L)).thenReturn(datum);
        when(userDatumCoreService.getRawPhone(7L)).thenReturn("13800138000");

        service.unbindPhone(7L, "13800138000", null);

        assertNull(datum.getPhoneEncrypted());
        assertNull(datum.getPhoneHash());
        assertEquals(false, datum.getPhoneVerified());
        verify(userDatumRepo).save(datum);
    }

    @Test
    void initialEmailBindingActivatesAStoredUnverifiedEmail() {
        String email = "old@example.com";
        UserDatum datum = new UserDatum();
        datum.setEmailVerified(false);
        when(userDatumCoreService.getUserDatum(7L)).thenReturn(datum);
        when(userDatumCoreService.getRawEmail(7L)).thenReturn(email);
        when(verificationService.sendCodeForAuthenticated(
                email, VerifyChannel.EMAIL, VerifyScene.ACTIVATE))
                .thenReturn(CodeResult.success(email, VerifyChannel.EMAIL).withKey("verify-resend"));

        service.bindInitialEmail(7L, null, null);

        verify(redisHelperHolder).set(
                "op:verify:context:contact:email:7:verify-resend",
                "activate|" + email, Duration.ofMinutes(30));
        verify(userDatumCoreService, never()).validateEmailAvailable(anyLong(), any());
    }

    @Test
    void initialEmailBindingRequiresAnEmailWhenNoneIsStored() {
        UserDatum datum = new UserDatum();
        datum.setEmailVerified(false);
        when(userDatumCoreService.getUserDatum(7L)).thenReturn(datum);
        when(userDatumCoreService.getRawEmail(7L)).thenReturn(null);

        BizException error = assertThrows(BizException.class,
                () -> service.bindInitialEmail(7L, " ", null));

        assertEquals(BaseResponseCode.EMAIL_NOT_FOUND.getCode(), error.getErrorCode());
        verifyNoInteractions(verificationService);
    }

    @Test
    void verifyingInitialEmailPersistsThePendingBinding() {
        String key = "op:verify:context:contact:email:7:verify-bind";
        UserDatum datum = new UserDatum();
        datum.setEmailVerified(false);
        when(userDatumCoreService.getUserDatum(7L)).thenReturn(datum);
        when(redisHelperHolder.getValue(key)).thenReturn("change|first@example.com");

        service.verifyInitialEmail("verify-bind", "123456", 7L, null);

        verify(verificationService).verifyCode(
                "first@example.com", VerifyScene.ACTIVATE, VerifyChannel.EMAIL, "verify-bind", "123456");
        verify(userDatumCoreService).saveNewEmail(7L, "first@example.com", true);
        verify(redisHelperHolder).del(key);
    }

    @Test
    void verifyingInitialEmailRejectsAnAlreadyVerifiedAccount() {
        UserDatum datum = new UserDatum();
        datum.setEmailVerified(true);
        when(userDatumCoreService.getUserDatum(7L)).thenReturn(datum);

        BizException error = assertThrows(BizException.class,
                () -> service.verifyInitialEmail("verify-bind", "123456", 7L, null));

        assertEquals(BaseResponseCode.EMAIL_ALREADY_VERIFIED.getCode(), error.getErrorCode());
        verifyNoInteractions(verificationService);
    }

    @Test
    void unbindingPhoneRejectsAMismatchedNumber() {
        UserDatum datum = new UserDatum();
        datum.setEmailVerified(true);
        when(userDatumCoreService.getUserDatum(7L)).thenReturn(datum);
        when(userDatumCoreService.getRawPhone(7L)).thenReturn("13800138000");

        BizException error = assertThrows(BizException.class,
                () -> service.unbindPhone(7L, "13900139000", null));

        assertEquals(BaseResponseCode.PHONE_NUMBER_EMPTY_OR_INVALID.getCode(), error.getErrorCode());
        verify(userDatumRepo, never()).save(any());
    }

    @Test
    void unverifiedEmailCanStillBeUnbound() {
        UserDatum datum = new UserDatum();
        datum.setEmailVerified(false);
        datum.setEmailEncrypted("email-cipher");
        datum.setEmailHash("email-hash");
        when(userDatumCoreService.getRawEmail(7L)).thenReturn("pending@example.com");
        when(userDatumCoreService.getUserDatum(7L)).thenReturn(datum);

        service.unbindEmail(7L, "pending@example.com", null);

        assertNull(datum.getEmailEncrypted());
        assertNull(datum.getEmailHash());
        assertEquals(false, datum.getEmailVerified());
        verify(userDatumRepo).save(datum);
    }

    @Test
    void forgotPasswordPrefersEmailWhenBothContactsAreBound() {
        String email = "primary@example.com";
        when(userCoreService.resolveUid("tester")).thenReturn(7L);
        when(userDatumCoreService.getRawEmail(7L)).thenReturn(email);
        when(userDatumCoreService.getRawPhone(7L)).thenReturn("13800138000");
        when(verificationService.sendCodeForAuthenticated(
                email, VerifyChannel.EMAIL, VerifyScene.FORGOT_PASSWORD))
                .thenReturn(CodeResult.success(email, VerifyChannel.EMAIL).withKey("fp-key"));

        String key = service.initiateForgotPasswordReAuth("tester");

        assertEquals("fp-key", key);
        verify(verificationService).sendCodeForAuthenticated(
                email, VerifyChannel.EMAIL, VerifyScene.FORGOT_PASSWORD);
        verify(verificationService, never()).sendCodeForAuthenticated(
                eq("13800138000"), eq(VerifyChannel.SMS), eq(VerifyScene.FORGOT_PASSWORD));
    }
}
