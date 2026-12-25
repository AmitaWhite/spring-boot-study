package com.example.demo.notes.tspeed.app.member;

import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class MemberController {

    private final MemberService service;

    public MemberController(MemberService service) {
        this.service = service;
    }

    public record JoinRequest(String email, String name) {}

    @PostMapping("/members")
    public ResponseEntity<Map<String, Object>> join(@RequestBody JoinRequest req) {
        Member m = service.join(req.email(), req.name());
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", m.getId()));
    }

    @GetMapping("/members/count")
    public Map<String, Object> count() {
        return Map.of("count", service.count());
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<Map<String, Object>> duplicate() {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "duplicate"));
    }
}
