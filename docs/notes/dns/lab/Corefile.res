# 리졸버(resolver) — 앱이 묻는 곳. 답을 갖고 있지 않고 권한 서버에 물어 온 답을 TTL 동안 캐시한다.
# cache 기본값: 성공 답은 최대 3600초, 없음(NXDOMAIN · NODATA)은 최대 1800초, 최소 5초.
.:53 {
    forward . 172.29.53.53
    cache
    log
    errors
}
