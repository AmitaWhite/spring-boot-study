# tcpdump -nn -ttttt 출력을 80칸 표로 줄인다. cap.sh 가 부른다.
#   IP 주소는 컨테이너 이름(cli · srv)으로, options [...] 는 지운다.
#   시각은 첫 패킷부터의 ms 다. SACK 이 붙은 줄은 그 아래에 블록을 적는다.
my %name = (shift(@ARGV) => 'cli', shift(@ARGV) => 'srv');
print "  시각(ms)  보낸 쪽 → 받는 쪽      플래그 seq         ack            win  길이\n";
while (<STDIN>) {
  chomp;
  if (/^\s*(\d+):(\d+):(\d+\.\d+) IP (\S+)\.(\d+) > (\S+)\.(\d+): Flags \[([^\]]+)\](.*)$/) {
    my ($ms, $src, $sp, $dst, $dp, $fl, $rest) =
      (($1 * 3600 + $2 * 60 + $3) * 1000, $4, $5, $6, $7, $8, $9);
    my ($seq) = $rest =~ /seq (\S+?),/;
    my ($ack) = $rest =~ /ack (\d+)/;
    my ($win) = $rest =~ /win (\d+)/;
    my ($len) = $rest =~ /length (\d+)/;
    my $dir = ($name{$src} // $src) . ":$sp → " . ($name{$dst} // $dst) . ":$dp";
    printf "%10.3f  %-22s %-6s %-11s %-11s %6s %5s\n",
      $ms, $dir, "[$fl]", $seq // '', $ack // '', $win // '', $len // '';
    if ($rest =~ /sack \d+ ((?:\{\d+:\d+\})+)/) {
      print "            └ SACK $1\n";
    }
  } else {
    print substr($_, 0, 80), "\n";
  }
}
