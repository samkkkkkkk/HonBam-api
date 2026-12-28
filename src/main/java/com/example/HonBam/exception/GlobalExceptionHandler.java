package com.example.HonBam.exception;

import com.example.HonBam.exception.dto.ErrorResponse;
import lombok.extern.slf4j.Slf4j;
import org.apache.catalina.connector.ClientAbortException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import javax.servlet.http.HttpServletRequest;
import javax.validation.ConstraintViolation;
import javax.validation.ConstraintViolationException;
import javax.validation.ElementKind;
import javax.validation.Path;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final String SERVER_ERROR_MESSAGE = "서버 오류가 발생했습니다. 잠시 후 다시 시도해주세요.";

    @ExceptionHandler(UserNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleUserNotFoundException(UserNotFoundException ex) {
        return ResponseEntity
                .status(HttpStatus.NOT_FOUND)
                .body(new ErrorResponse("USER_NOT_FOUND", ex.getMessage()));
    }

    @ExceptionHandler(ChatRoomNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleChatRoomNotFoundException(ChatRoomNotFoundException ex) {
        return ResponseEntity
                .status(HttpStatus.NOT_FOUND)
                .body(new ErrorResponse("CHAT_ROOM_NOT_FOUND", ex.getMessage()));
    }

    @ExceptionHandler(ChatRoomAccessException.class)
    public ResponseEntity<ErrorResponse> handleChatRoomAccessException(ChatRoomAccessException ex) {
        return ResponseEntity
                .status(HttpStatus.FORBIDDEN)
                .body(new ErrorResponse("CHAT_ROOM_ACCESS_DENIED", ex.getMessage()));
    }

    @ExceptionHandler(ChatRoomValidationException.class)
    public ResponseEntity<ErrorResponse> handleChatRoomValidationException(ChatRoomValidationException ex) {
        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(new ErrorResponse("CHAT_ROOM_NOT_VALIDATED", ex.getMessage()));
    }

    @ExceptionHandler(MessageSendException.class)
    public ResponseEntity<ErrorResponse> handleMessageSendException(MessageSendException ex) {

        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(new ErrorResponse("MESSAGE_SEND_ERROR", ex.getMessage()));
    }

    @ExceptionHandler(PostNotFoundException.class)
    public ResponseEntity<ErrorResponse> handlePostNotFoundException(PostNotFoundException exception) {
        return ResponseEntity
                .status(HttpStatus.NOT_FOUND)
                .body(new ErrorResponse("POST_NOT_FOUND", exception.getMessage()));
    }

    @ExceptionHandler(CommentNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleCommentNotFountException(CommentNotFoundException ex) {
        return ResponseEntity
                .status(HttpStatus.NOT_FOUND)
                .body(new ErrorResponse("COMMENT_NOT_FOUND", ex.getMessage()));
    }

    @ExceptionHandler(InvalidRefreshTokenException.class)
    public ResponseEntity<ErrorResponse> handleInvalidateRefreshTokenException(InvalidRefreshTokenException e) {
        return ResponseEntity
                .status(HttpStatus.UNAUTHORIZED)
                .body(new ErrorResponse("INVALID_REFRESH_TOKEN", e.getMessage()));
    }

    @ExceptionHandler(PaymentAccessException.class)
    public ResponseEntity<ErrorResponse> handlePaymentAccessException(PaymentAccessException ex) {
        return ResponseEntity
                .status(HttpStatus.FORBIDDEN)
                .body(new ErrorResponse("PAYMENT_ACCESS_DENIED", ex.getMessage()));
    }

    @ExceptionHandler(MediaAccessException.class)
    public ResponseEntity<ErrorResponse> handleMediaAccessException(MediaAccessException ex) {
        return ResponseEntity
                .status(HttpStatus.FORBIDDEN)
                .body(new ErrorResponse("MEDIA_ACCESS_DENIED", ex.getMessage()));
    }

    // 다른 사람의 게시글, 댓글, 파일을 수정·삭제·사용하려는 경우
    @ExceptionHandler(CustomUnauthorizedException.class)
    public ResponseEntity<ErrorResponse> handleNotOwner(CustomUnauthorizedException ex) {
        return ResponseEntity
                .status(HttpStatus.FORBIDDEN)
                .body(new ErrorResponse("NOT_OWNER", ex.getMessage()));
    }

    // 요청이 잘못된 경우. 메시지를 사용자에게 그대로 보여준다.
    @ExceptionHandler({
            BadRequestException.class,
            DuplicateEmailException.class,
            InvalidPasswordException.class,
            NoRegisteredArgumentsException.class,
            OrderNotFoundException.class,
            SubscriptionNotFoundException.class
    })
    public ResponseEntity<String> handleBadRequest(RuntimeException ex, HttpServletRequest request) {
        log.warn("잘못된 요청: {} {} - {}", request.getMethod(), request.getRequestURI(), ex.getMessage());
        return ResponseEntity.badRequest().body(ex.getMessage());
    }

    // 쿼리 파라미터와 목록 본문의 검증 실패. 엔티티를 저장하다 생긴 위반은 서버 문제이므로 500으로 응답한다.
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<String> handleConstraintViolation(ConstraintViolationException ex, HttpServletRequest request) {
        boolean fromRequest = ex.getConstraintViolations().stream().allMatch(v -> v.getExecutableParameters() != null);
        if (!fromRequest) {
            return handleUnexpectedException(ex, request);
        }
        String message = invalidFieldsMessage(ex.getConstraintViolations().stream()
                .map(GlobalExceptionHandler::fieldName));
        log.warn("잘못된 요청: {} {} - {}", request.getMethod(), request.getRequestURI(), message);
        return ResponseEntity.badRequest().body(message);
    }

    // @PreAuthorize로 막힌 요청
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAccessDenied(AccessDeniedException ex) {
        return ResponseEntity
                .status(HttpStatus.FORBIDDEN)
                .body(new ErrorResponse("FORBIDDEN", "FORBIDDEN"));
    }

    // 토스, 카카오 등 외부 API가 오류를 응답한 경우. 응답 본문은 로그에만 남긴다.
    @ExceptionHandler({RestClientResponseException.class, WebClientResponseException.class})
    public ResponseEntity<String> handleExternalApiException(RuntimeException ex, HttpServletRequest request) {
        String body = ex instanceof WebClientResponseException
                ? ((WebClientResponseException) ex).getResponseBodyAsString()
                : ((RestClientResponseException) ex).getResponseBodyAsString();
        log.error("외부 API 오류: {} {} - {}", request.getMethod(), request.getRequestURI(), body, ex);
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body("외부 서비스에서 요청을 처리하지 못했습니다.");
    }

    // 응답을 받기 전에 클라이언트가 연결을 끊은 경우. 보낼 곳이 없으므로 응답을 만들지 않는다.
    @ExceptionHandler(ClientAbortException.class)
    public void handleClientAbort(ClientAbortException ex) {
        log.debug("클라이언트가 연결을 끊음: {}", ex.getMessage());
    }

    // 입력값 검증 실패, 읽을 수 없는 본문, 지원하지 않는 메서드 등 스프링이 던지는 예외는 부모 클래스가 상태 코드를 정한다.
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, Object body, HttpHeaders headers, HttpStatus status, WebRequest request) {
        if (status.is5xxServerError()) {
            log.error("예상하지 못한 오류: {}", request.getDescription(false), ex);
            return new ResponseEntity<>(SERVER_ERROR_MESSAGE, headers, status);
        }
        log.warn("잘못된 요청: {} - {}", request.getDescription(false), ex.getClass().getSimpleName());
        return new ResponseEntity<>(badRequestMessage(ex), headers, status);
    }

    // 입력한 값은 비밀번호일 수 있으므로 항목 이름만 알린다.
    private static String badRequestMessage(Exception ex) {
        if (ex instanceof BindException) {
            return invalidFieldsMessage(((BindException) ex).getFieldErrors().stream().map(FieldError::getField));
        }
        return "잘못된 요청입니다.";
    }

    private static String invalidFieldsMessage(Stream<String> fields) {
        return "입력값을 확인해주세요: " + fields.distinct().sorted().collect(Collectors.joining(", "));
    }

    // 경로(예: completeUpload.requests[0].fileKey)에서 마지막 항목 이름만 꺼낸다.
    private static String fieldName(ConstraintViolation<?> violation) {
        String name = "";
        for (Path.Node node : violation.getPropertyPath()) {
            if (node.getKind() == ElementKind.PARAMETER || node.getKind() == ElementKind.PROPERTY) {
                name = node.getName();
            }
        }
        return name;
    }

    // 그 밖의 모든 예외. OutOfMemoryError 같은 Error도 스프링이 예외로 감싸 여기로 온다.
    // 내부 정보가 담길 수 있는 메시지는 로그에만 남기고 응답에는 넣지 않는다.
    @ExceptionHandler(Exception.class)
    public ResponseEntity<String> handleUnexpectedException(Exception ex, HttpServletRequest request) {
        log.error("예상하지 못한 오류: {} {}", request.getMethod(), request.getRequestURI(), ex);
        return new ResponseEntity<>(SERVER_ERROR_MESSAGE, HttpStatus.INTERNAL_SERVER_ERROR);
    }
}
