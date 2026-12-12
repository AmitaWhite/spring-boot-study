-- 레플리카: 원본에 붙어 GTID 위치를 스스로 찾게(AUTO_POSITION) 한다.
-- 원본이 아직 준비 중이면 1초마다 다시 붙는다(SOURCE_CONNECT_RETRY).
CHANGE REPLICATION SOURCE TO
  SOURCE_HOST = 'source',
  SOURCE_USER = 'repl',
  SOURCE_PASSWORD = 'repl',
  SOURCE_AUTO_POSITION = 1,
  SOURCE_CONNECT_RETRY = 1,
  GET_SOURCE_PUBLIC_KEY = 1;
START REPLICA;
-- 앱이 실수로 레플리카에 쓰지 못하게 막는다 (10절 실험에서 잠깐 끈다)
SET PERSIST super_read_only = ON;
