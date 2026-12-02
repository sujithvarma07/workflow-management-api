package com.relic.backend.repository;

import com.relic.backend.entity.Approval;
import com.relic.backend.entity.ApprovalStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ApprovalRepository extends JpaRepository<Approval, Long> {

    // ApprovalResponse reads task/requestedBy/decidedBy on every row
    // (ApprovalServiceImpl.toResponse) - all three LAZY associations are
    // fetched eagerly here for the same N+1 reason as TaskRepository's
    // "project" attribute graph.
    @EntityGraph(attributePaths = {"task", "requestedBy", "decidedBy"})
    Page<Approval> findByStatus(ApprovalStatus status, Pageable pageable);

    @EntityGraph(attributePaths = {"task", "requestedBy", "decidedBy"})
    Page<Approval> findByTaskId(Long taskId, Pageable pageable);

    @EntityGraph(attributePaths = {"task", "requestedBy", "decidedBy"})
    Page<Approval> findByTaskIdAndStatus(Long taskId, ApprovalStatus status, Pageable pageable);

    Optional<Approval> findByTaskIdAndStatus(Long taskId, ApprovalStatus status);

    boolean existsByTaskIdAndStatus(Long taskId, ApprovalStatus status);

    @Override
    @EntityGraph(attributePaths = {"task", "requestedBy", "decidedBy"})
    Page<Approval> findAll(Pageable pageable);
}
