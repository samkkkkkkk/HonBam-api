package com.example.HonBam.filter;

import com.example.HonBam.exception.dto.ErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.context.SecurityContextHolder;


@Component
@RequiredArgsConstructor
@Slf4j
public class JwtExceptionFilter extends OncePerRequestFilter {

    private final ObjectMapper objectMapper;

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        try {
            // 예외가 발생하지 않으면 Auth Filter로 통과
            filterChain.doFilter(request,response);
        } catch (JwtException e) {
            //토큰이 만료 되었을 시 Auth Filter에서 강제 예외 발생 -> 앞에있는 Exception filter로 전달
            SecurityContextHolder.clearContext();

            //  Access Token 만료
            if (e instanceof ExpiredJwtException) {
                setErrorResponse(response, 401, "ACCESS_TOKEN_EXPIRED");
                return;
            }

            // 토큰 타입 오류
            if ("INVALID_TOKEN_TYPE:ACCESS".equals(e.getMessage())) {
                setErrorResponse(response, 401, "INVALID_TOKEN_TYPE");
                return;
            }

            // 기타 JWT 관련 오류
            setErrorResponse(response,401, "INVALID_JWT");

        }
    }

    private void setErrorResponse(HttpServletResponse response,
                                  int status,
                                  String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json; charset=UTF-8");

        objectMapper.writeValue(response.getWriter(), new ErrorResponse(message, message));
    }
}
