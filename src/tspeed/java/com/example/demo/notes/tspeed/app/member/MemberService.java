package com.example.demo.notes.tspeed.app.member;

import com.example.demo.notes.tspeed.app.ext.MailSender;
import com.example.demo.notes.tspeed.app.ext.PriceClient;
import com.example.demo.notes.tspeed.app.ext.Seen;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class MemberService {

    private final MemberRepository members;
    private final TeamRepository teams;
    private final MailSender mailSender;
    private final PriceClient priceClient;

    public MemberService(
            MemberRepository members, TeamRepository teams, MailSender mailSender, PriceClient priceClient) {
        this.members = members;
        this.teams = teams;
        this.mailSender = mailSender;
        this.priceClient = priceClient;
    }

    @Transactional
    public Member join(String email, String name) {
        Seen.thread = Thread.currentThread().getName();
        Seen.tx = TransactionSynchronizationManager.getCurrentTransactionName();
        Member m = members.save(new Member(email, name, null));
        mailSender.send(email, "가입을 환영합니다");
        return m;
    }

    @Transactional
    public Long createTeam(String name, String... memberEmails) {
        Team team = teams.save(new Team(name));
        for (String email : memberEmails) {
            members.save(new Member(email, email, team));
        }
        return team.getId();
    }

    /** 변경 감지로 바꾼다. UPDATE 는 flush(보통 커밋 직전) 때 나간다. */
    @Transactional
    public Member changeEmail(Long id, String email) {
        Member m = members.findById(id).orElseThrow();
        m.changeEmail(email);
        return m;
    }

    @Transactional
    public Member rename(Long id, String name) {
        Member m = members.findById(id).orElseThrow();
        m.rename(name);
        return m;
    }

    @Transactional(readOnly = true)
    public Team findTeam(Long id) {
        return teams.findById(id).orElseThrow();
    }

    @Transactional(readOnly = true)
    public long count() {
        return members.count();
    }

    public int welcomePrice() {
        return priceClient.price("welcome");
    }
}
