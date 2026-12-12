package com.yms.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.auth.service.SignupMailService.ReservedMail;
import com.yms.integration.mail.MailGateway;
import com.yms.user.service.UserLookupService;
import java.net.InetAddress;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Queue;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

class SignupMailServiceTest {

    private static final InetAddress SOURCE = InetAddress.getLoopbackAddress();
    private static final String REGISTERED = "known@example.com";
    private static final String NEW_ADDRESS = "fresh@example.com";
    private static final String ORIGIN = "https://yms.example";
    private final AuthRateLimitService limits = mock(AuthRateLimitService.class);
    private final SignupTokenService tokens = mock(SignupTokenService.class);
    private final UserLookupService users = mock(UserLookupService.class);
    private final MailGateway mail = mock(MailGateway.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final Queue<Runnable> mailbox = new ArrayDeque<>();
    private final SignupMailService service = new SignupMailService(limits, tokens, mock(GoogleSignupCookie.class),
            mock(SessionService.class), users, mail, events, mailbox::add, ORIGIN, Clock.systemUTC());

    @Test
    void bothAddressesHaveTheSameAdmissionPathBeforePrivateMailDispatch() {
        when(users.existsByEmail(REGISTERED)).thenReturn(true);
        when(tokens.issueEmail(NEW_ADDRESS)).thenReturn("test-link-token");

        assertThatCode(() -> service.acceptEmail(" Known@Example.com ", SOURCE)).doesNotThrowAnyException();
        assertThatCode(() -> service.acceptEmail(NEW_ADDRESS, SOURCE)).doesNotThrowAnyException();
        verify(limits).reserveSignupMail(REGISTERED, SOURCE);
        verify(limits).reserveSignupMail(NEW_ADDRESS, SOURCE);
        verifyNoInteractions(users, tokens, mail);
        assertThat(mailbox).isEmpty();

        ArgumentCaptor<ReservedMail> dispatches = ArgumentCaptor.forClass(ReservedMail.class);
        verify(events, times(2)).publishEvent(dispatches.capture());
        dispatches.getAllValues().forEach(service::afterCommit);
        assertThat(mailbox).hasSize(2);
        verifyNoInteractions(users, tokens, mail);

        mailbox.remove().run();
        mailbox.remove().run();
        verify(users).existsByEmail(REGISTERED);
        verify(users).existsByEmail(NEW_ADDRESS);
        verify(tokens).issueEmail(NEW_ADDRESS);
        verify(mail).deliver(eq(NEW_ADDRESS), eq("YMS 가입 이메일 확인"), contains(ORIGIN + "/signup/confirm#token=test-link-token"));
        verifyNoMoreInteractions(tokens, mail);
    }

    @Test
    void smtpFailureAfterAcceptanceDoesNotRetryOrUndoTheReservation() {
        when(tokens.issueEmail(NEW_ADDRESS)).thenReturn("test-link-token");
        doThrow(new ApiException(ApiErrorCode.SERVICE_UNAVAILABLE)).when(mail).deliver(eq(NEW_ADDRESS),
                eq("YMS 가입 이메일 확인"), contains("test-link-token"));

        service.acceptEmail(NEW_ADDRESS, SOURCE);
        ArgumentCaptor<ReservedMail> event = ArgumentCaptor.forClass(ReservedMail.class);
        verify(events).publishEvent(event.capture());
        service.afterCommit(event.getValue());

        assertThatCode(mailbox.remove()::run).doesNotThrowAnyException();
        assertThat(mailbox).isEmpty();
        verify(limits).reserveSignupMail(NEW_ADDRESS, SOURCE);
        verify(tokens).issueEmail(NEW_ADDRESS);
        verify(mail).deliver(eq(NEW_ADDRESS), eq("YMS 가입 이메일 확인"), contains("test-link-token"));
        verifyNoMoreInteractions(limits, tokens, mail);
    }
}
