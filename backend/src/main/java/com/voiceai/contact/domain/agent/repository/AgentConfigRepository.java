package com.voiceai.contact.domain.agent.repository;

import com.voiceai.contact.domain.agent.entity.AgentConfigEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface AgentConfigRepository extends JpaRepository<AgentConfigEntity, UUID> {
    Optional<AgentConfigEntity> findByAgentId(UUID agentId);
}
