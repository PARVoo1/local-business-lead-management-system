package com.echohype.lead.management.repository;

import com.echohype.lead.management.entity.Message;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface MessageRepository extends JpaRepository<Message, Long> {

    boolean existsByExternalMessageId(String externalMessageId);

    List<Message> findByLeadIdOrderByCreatedAtAsc(Long leadId);
}
