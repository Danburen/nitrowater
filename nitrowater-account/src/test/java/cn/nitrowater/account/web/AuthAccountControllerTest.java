package cn.nitrowater.account.web;

import cn.nitrowater.account.web.controller.auth.AuthAccountController;
import cn.nitrowater.account.web.dto.request.EmailBindReq;
import cn.nitrowater.account.web.dto.request.EmailChangeVerifyReq;
import cn.nitrowater.account.web.dto.request.PhoneReAuthReq;
import cn.nitrowater.account.web.dto.request.ReAuthReq;
import cn.nitrowater.account.web.dto.response.EmailChangeVo;
import cn.nitrowater.account.web.dto.response.ReAuthInfoResp;
import cn.nitrowater.account.web.dto.response.ReAuthKeyVo;
import cn.nitrowater.core.api.auth.VerifyChannel;
import cn.nitrowater.core.api.auth.VerifyScene;
import cn.nitrowater.core.api.req.auth.DeviceInfo;
import cn.nitrowater.core.api.resp.auth.CodeResult;
import cn.nitrowater.core.application.account.AccountCoreService;
import cn.nitrowater.core.application.auth.SingleUseTokenService;
import cn.nitrowater.core.application.auth.code.VerificationService;
import cn.nitrowater.core.application.user.UserCoreService;
import cn.nitrowater.core.application.user.UserDatumCoreService;
import cn.nitrowater.core.infrastructure.utils.context.AuthContext;
import cn.nitrowater.core.infrastructure.utils.context.UserCtxHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Guards the account-center endpoint contracts that changed with the email-first identity model:
 * initial email binding needs only the authenticated session, phone unbinding consumes an UNBIND
 * re-auth token, and re-auth defaults to email.
 */
class AuthAccountControllerTest {

    private AccountCoreService accountCoreService;
    private VerificationService verificationService;
    private UserDatumCoreService userDatumCoreService;
    private SingleUseTokenService singleUseTokenService;
    private AuthAccountController controller;

    @BeforeEach
    void setUp() {
        accountCoreService = mock(AccountCoreService.class);
        verificationService = mock(VerificationService.class);
        userDatumCoreService = mock(UserDatumCoreService.class);
        singleUseTokenService = mock(SingleUseTokenService.class);
        controller = new AuthAccountController(
                accountCoreService,
                verificationService,
                userDatumCoreService,
                mock(UserCoreService.class),
                singleUseTokenService);
        UserCtxHolder.set(new AuthContext(7L, null, null, Locale.ENGLISH, "127.0.0.1"));
    }

    @AfterEach
    void tearDown() {
        UserCtxHolder.remove();
    }

    @Test
    void bindInitialEmailUsesTheSessionWithoutAReAuthToken() {
        DeviceInfo device = deviceInfo();
        EmailBindReq body = new EmailBindReq();
        body.setEmail("first@example.com");
        body.setDeviceInfo(device);
        when(accountCoreService.bindInitialEmail(7L, "first@example.com", device))
                .thenReturn(CodeResult.success("first@example.com", VerifyChannel.EMAIL)
                        .withKey("verify-bind"));

        EmailChangeVo result = controller.bindInitialEmail(body).getData();

        assertThat(result.getVerifyKey()).isEqualTo("verify-bind");
        verify(accountCoreService).bindInitialEmail(7L, "first@example.com", device);
        verifyNoInteractions(singleUseTokenService);
    }

    @Test
    void verifyInitialEmailUsesTheSessionUid() {
        DeviceInfo device = deviceInfo();
        EmailChangeVerifyReq body = new EmailChangeVerifyReq();
        body.setVerifyKey("verify-bind");
        body.setCode("123456");
        body.setDeviceInfo(device);

        controller.verifyInitialEmail(body);

        verify(accountCoreService).verifyInitialEmail("verify-bind", "123456", 7L, device);
        verifyNoInteractions(singleUseTokenService);
    }

    @Test
    void unbindPhoneConsumesAnUnbindTokenAndDelegatesToTheService() {
        DeviceInfo device = deviceInfo();
        PhoneReAuthReq body = new PhoneReAuthReq();
        body.setReAuthToken("re-auth-token");
        body.setPhone("13800138000");
        body.setDeviceInfo(device);
        when(singleUseTokenService.consumeVerifyToken("re-auth-token", VerifyScene.UNBIND.name()))
                .thenReturn(7L);

        controller.unbindPhone(body);

        verify(singleUseTokenService).consumeVerifyToken("re-auth-token", VerifyScene.UNBIND.name());
        verify(accountCoreService).unbindPhone(7L, "13800138000", device);
    }

    @Test
    void reAuthInfoListsEmailBeforePhone() {
        when(userDatumCoreService.getRawPhone(7L)).thenReturn("13800138000");
        when(userDatumCoreService.getRawEmail(7L)).thenReturn("primary@example.com");

        ReAuthInfoResp info = controller.getReAuthInfo().getData();

        assertThat(info.getAvailableChannels()).containsExactly("EMAIL", "SMS");
    }

    @Test
    void reAuthDefaultsToEmailWhenBothContactsAreBound() {
        when(userDatumCoreService.getRawEmail(7L)).thenReturn("primary@example.com");
        when(userDatumCoreService.getRawPhone(7L)).thenReturn("13800138000");
        when(verificationService.sendCodeForAuthenticated(
                "primary@example.com", VerifyChannel.EMAIL, VerifyScene.CHANGE_EMAIL))
                .thenReturn(CodeResult.success("primary@example.com", VerifyChannel.EMAIL)
                        .withKey("re-auth-key"));
        ReAuthReq body = new ReAuthReq();
        body.setScene(VerifyScene.CHANGE_EMAIL);

        ReAuthKeyVo result = controller.reAuth(body).getData();

        assertThat(result.getReAuthKey()).isEqualTo("re-auth-key");
        verify(verificationService).sendCodeForAuthenticated(
                "primary@example.com", VerifyChannel.EMAIL, VerifyScene.CHANGE_EMAIL);
        verify(verificationService, org.mockito.Mockito.never()).sendCodeForAuthenticated(
                eq("13800138000"), eq(VerifyChannel.SMS), eq(VerifyScene.CHANGE_EMAIL));
    }

    @Test
    void reAuthFallsBackToPhoneForLegacyAccountsWithoutEmail() {
        when(userDatumCoreService.getRawEmail(7L)).thenReturn(null);
        when(userDatumCoreService.getRawPhone(7L)).thenReturn("13800138000");
        when(verificationService.sendCodeForAuthenticated(
                "13800138000", VerifyChannel.SMS, VerifyScene.RESET_PASSWORD))
                .thenReturn(CodeResult.success("13800138000", VerifyChannel.SMS)
                        .withKey("legacy-key"));
        ReAuthReq body = new ReAuthReq();
        body.setScene(VerifyScene.RESET_PASSWORD);

        ReAuthKeyVo result = controller.reAuth(body).getData();

        assertThat(result.getReAuthKey()).isEqualTo("legacy-key");
        verify(verificationService).sendCodeForAuthenticated(
                "13800138000", VerifyChannel.SMS, VerifyScene.RESET_PASSWORD);
    }

    private static DeviceInfo deviceInfo() {
        DeviceInfo device = new DeviceInfo();
        device.setDeviceFp("fp-test");
        device.setOs("test-os");
        device.setBrowser("test-browser");
        return device;
    }
}
