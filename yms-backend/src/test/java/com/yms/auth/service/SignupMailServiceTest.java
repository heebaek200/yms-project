package com.yms.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.auth.service.SignupMailService.ReservedMail;
import com.yms.integration.google.GoogleIdentity;
import com.yms.integration.mail.MailGateway;
import com.yms.user.service.UserLookupService;
import com.yms.workspace.repository.WorkspaceInvitationRepository;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Queue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class SignupMailServiceTest {

    @Test
    void buttonAndCopyLinkEscapeHtmlWithoutChangingTheFragment() {
        String url = "https://yms.example/signup/confirm?x=1&y=2#token=abc-_";
        String escaped = url.replace("&", "&amp;");
        String html = SignupMailContent.html(url);
        assertThat(html.split("href=\"" + java.util.regex.Pattern.quote(escaped) + "\"", -1)).hasSize(3);
        assertThat(html).contains("가입 계속하기</a>", ">" + escaped + "</a>", "30분").doesNotContain("{{link}}");
        assertThat(SignupMailContent.text(url)).endsWith(url);
    }

    private static final InetAddress SOURCE = InetAddress.getLoopbackAddress();
    private static final String REGISTERED = "known@example.com";
    private static final String NEW_ADDRESS = "fresh@example.com";
    private static final String ORIGIN = "https://yms.example";
    private final AuthRateLimitService limits = mock(AuthRateLimitService.class);
    private final SignupTokenService tokens = mock(SignupTokenService.class);
    private final UserLookupService users = mock(UserLookupService.class);
    private final MailGateway mail = mock(MailGateway.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final Queue<Runnable> mailbox = new ArrayDeque<>();
    private final SignupMailService service = new SignupMailService(limits, tokens, mock(GoogleSignupCookie.class),
            mock(SessionService.class), users, mail, events, mailbox::add, ORIGIN, Clock.systemUTC(), transactions,
            mock(WorkspaceInvitationRepository.class));

    @BeforeEach
    void openTokenTransaction() {
        when(transactions.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
    }

    @Test
    void bothAddressesHaveTheSameAdmissionPathBeforePrivateMailDispatch() {
        when(users.existsByEmail(REGISTERED)).thenReturn(true);
        when(tokens.issueEmail(NEW_ADDRESS)).thenReturn("test-link-token");

        assertThatCode(() -> service.acceptEmail(" Known@Example.com ", SOURCE, null)).doesNotThrowAnyException();
        assertThatCode(() -> service.acceptEmail(NEW_ADDRESS, SOURCE, null)).doesNotThrowAnyException();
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
        InOrder delivery = inOrder(transactions, limits, users, tokens, mail);
        delivery.verify(transactions).getTransaction(any());
        delivery.verify(limits).lockSignupAddress(REGISTERED);
        delivery.verify(users).existsByEmail(REGISTERED);
        delivery.verify(transactions).commit(any());
        delivery.verify(transactions).getTransaction(any());
        delivery.verify(limits).lockSignupAddress(NEW_ADDRESS);
        delivery.verify(users).existsByEmail(NEW_ADDRESS);
        delivery.verify(tokens).issueEmail(NEW_ADDRESS);
        delivery.verify(transactions).commit(any());
        delivery.verify(mail).deliver(eq(NEW_ADDRESS), eq("YMS 가입 이메일 확인"),
                contains(ORIGIN + "/signup/confirm#token=test-link-token"),
                contains("href=\"" + ORIGIN + "/signup/confirm#token=test-link-token\""));
        verifyNoMoreInteractions(tokens, mail);
    }

    @Test
    void googleMailSharesTheAddressLockAndCommitsItsTokenBeforeSmtp() {
        GoogleIdentity google = new GoogleIdentity("https://accounts.google.com", "subject", NEW_ADDRESS, "New", false);
        Instant reserved = Instant.parse("2026-12-12T07:00:00Z");
        when(tokens.issueGoogle(google, "cookie", "revision", reserved)).thenReturn("google-link-token");

        service.afterCommit(new ReservedMail(NEW_ADDRESS, google, "cookie", "revision", reserved, null));
        mailbox.remove().run();

        InOrder delivery = inOrder(transactions, limits, users, tokens, mail);
        delivery.verify(transactions).getTransaction(any());
        delivery.verify(limits).lockSignupAddress(NEW_ADDRESS);
        delivery.verify(users).existsByEmail(NEW_ADDRESS);
        delivery.verify(tokens).issueGoogle(google, "cookie", "revision", reserved);
        delivery.verify(transactions).commit(any());
        delivery.verify(mail).deliver(eq(NEW_ADDRESS), eq("YMS 가입 이메일 확인"),
                contains(ORIGIN + "/signup/google/confirm#token=google-link-token"),
                contains("href=\"" + ORIGIN + "/signup/google/confirm#token=google-link-token\""));
    }

    @Test
    void smtpFailureAfterAcceptanceDoesNotRetryOrUndoTheReservation() {
        when(tokens.issueEmail(NEW_ADDRESS)).thenReturn("test-link-token");
        doThrow(new ApiException(ApiErrorCode.SERVICE_UNAVAILABLE)).when(mail).deliver(eq(NEW_ADDRESS),
                eq("YMS 가입 이메일 확인"), contains("test-link-token"), contains("test-link-token"));

        service.acceptEmail(NEW_ADDRESS, SOURCE, null);
        ArgumentCaptor<ReservedMail> event = ArgumentCaptor.forClass(ReservedMail.class);
        verify(events).publishEvent(event.capture());
        service.afterCommit(event.getValue());

        assertThatCode(mailbox.remove()::run).doesNotThrowAnyException();
        assertThat(mailbox).isEmpty();
        verify(limits).reserveSignupMail(NEW_ADDRESS, SOURCE);
        verify(limits).lockSignupAddress(NEW_ADDRESS);
        verify(tokens).issueEmail(NEW_ADDRESS);
        verify(mail).deliver(eq(NEW_ADDRESS), eq("YMS 가입 이메일 확인"), contains("test-link-token"),
                contains("test-link-token"));
        verifyNoMoreInteractions(limits, tokens, mail);
    }
}
