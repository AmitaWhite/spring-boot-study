package com.example.demo.notes.valid.jpa;

import org.springframework.data.jpa.repository.JpaRepository;

public interface EmailRepo extends JpaRepository<EmailEntity, Long> {
}
