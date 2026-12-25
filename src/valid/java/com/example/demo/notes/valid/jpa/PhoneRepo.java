package com.example.demo.notes.valid.jpa;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PhoneRepo extends JpaRepository<PhoneEntity, Long> {
}
