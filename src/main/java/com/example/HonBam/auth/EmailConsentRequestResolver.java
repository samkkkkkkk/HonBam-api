package com.example.HonBam.auth;

import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.stereotype.Component;

import javax.servlet.http.HttpServletRequest;

/**
 * 이메일 제공을 거부한 사용자가 {@code ?consent=email}로 다시 시도하면 이메일 동의를 요청한다.
 *
 * <p>카카오는 scope에 적은 항목으로 동의 화면을 띄운다.
 */
@Component
@Profile("!test")
public class EmailConsentRequestResolver implements OAuth2AuthorizationRequestResolver {

    private final OAuth2AuthorizationRequestResolver delegate;

    public EmailConsentRequestResolver(ClientRegistrationRepository clientRegistrationRepository) {
        this.delegate = new DefaultOAuth2AuthorizationRequestResolver(clientRegistrationRepository,
                OAuth2AuthorizationRequestRedirectFilter.DEFAULT_AUTHORIZATION_REQUEST_BASE_URI);
    }

    @Override
    public OAuth2AuthorizationRequest resolve(HttpServletRequest request) {
        return withEmailConsent(request, delegate.resolve(request));
    }

    @Override
    public OAuth2AuthorizationRequest resolve(HttpServletRequest request, String clientRegistrationId) {
        return withEmailConsent(request, delegate.resolve(request, clientRegistrationId));
    }

    private OAuth2AuthorizationRequest withEmailConsent(HttpServletRequest request,
                                                        OAuth2AuthorizationRequest authorizationRequest) {
        if (authorizationRequest == null || !"email".equals(request.getParameter("consent"))) {
            return authorizationRequest;
        }
        return OAuth2AuthorizationRequest.from(authorizationRequest).scope("account_email").build();
    }
}
