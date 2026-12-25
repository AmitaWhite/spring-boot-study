package com.example.demo.notes.tspeed.app.member;

import org.springframework.stereotype.Component;

/**
 * 웹 요청 밖에서 도는 일(스케줄러 · 배치 · 메시지 소비자)의 흉내. 트랜잭션이 없다.
 * 서비스가 돌려준 엔티티의 지연 로딩 컬렉션을 여기서 건드린다(5-2절).
 */
@Component
public class TeamReportJob {

    private final MemberService service;

    public TeamReportJob(MemberService service) {
        this.service = service;
    }

    public String report(Long teamId) {
        Team team = service.findTeam(teamId);
        return team.getName() + " 팀 " + team.getMembers().size() + "명";
    }
}
