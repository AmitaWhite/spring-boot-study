# 대조군 서버(JDK가 아닌 서버). 18416에서 연결을 받고, 요청을 읽지 않은 채
# 0.2초 뒤 close()한다. shutdown()을 부르지 않으니 커널은 RST만 보낸다.
# pkt.sh up 이 서버 컨테이너에서 띄운다.
use strict;
use warnings;
use IO::Socket::INET;
$| = 1;
my $l = IO::Socket::INET->new(LocalPort => 18416, Listen => 128, ReuseAddr => 1)
  or die "18416: $!";
print "unread.pl: 18416 듣는 중\n";
while (my $c = $l->accept) {
  select(undef, undef, undef, 0.2);
  close $c;
}
