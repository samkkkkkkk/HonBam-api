package com.example.HonBam.exception;

/** 요청이 잘못됐을 때 던진다. 메시지가 400 응답에 그대로 나가므로 사용자에게 보여줄 문구만 넣는다. */
public class BadRequestException extends RuntimeException {
    public BadRequestException(String message) {
        super(message);
    }
}
