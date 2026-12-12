package com.yms.integration;

import com.yms.integration.google.GoogleOidcClient;
import com.yms.integration.mail.MailGateway;
import com.yms.integration.youtube.YouTubeClient;
import org.mockito.Mockito;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Test-profile adapters fail closed unless a test supplies the expected external responses. */
@Configuration(proxyBeanMethods = false)
@Profile("test")
class TestExternalAdapters {

    @Bean
    GoogleOidcClient googleOidcClient() {
        return externalStub(GoogleOidcClient.class);
    }

    @Bean
    MailGateway mailGateway() {
        return externalStub(MailGateway.class);
    }

    @Bean
    YouTubeClient youTubeClient() {
        return externalStub(YouTubeClient.class);
    }

    private static <T> T externalStub(Class<T> type) {
        return Mockito.mock(type, invocation -> {
            throw new AssertionError("Unexpected external call in test: " + invocation.getMethod().getName());
        });
    }
}
