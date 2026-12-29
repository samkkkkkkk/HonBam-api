package com.example.HonBam.auth;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

@Slf4j
@Component
@Profile("!test")
public class OAuth2FailureHandler implements AuthenticationFailureHandler {

    @Value("${app.oauth2.redirect.failure}")
    private String failureRedirectUrl;

    @Override
    public void onAuthenticationFailure(HttpServletRequest request,
                                        HttpServletResponse response,
                                        AuthenticationException exception) throws IOException, ServletException {
        String errorCode = exception instanceof OAuth2AuthenticationException
                ? ((OAuth2AuthenticationException) exception).getError().getErrorCode()
                : "login_failed";
        log.warn("소셜 로그인 실패: {} {}", errorCode, exception.getMessage());

        // 인코딩하지 않은 한글이 있으면 Tomcat이 Location 헤더를 빼서 빈 화면이 나온다
        String target = UriComponentsBuilder
                .fromUriString(failureRedirectUrl)
                .queryParam("error", "{errorCode}")
                .encode()
                .buildAndExpand(errorCode)
                .toUriString();
        response.sendRedirect(target);
    }
}
