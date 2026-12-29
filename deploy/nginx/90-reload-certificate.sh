#!/bin/sh
# 갱신된 인증서를 읽도록 nginx 설정을 주기적으로 다시 불러온다.
(while :; do sleep 12h; nginx -s reload; done) &
