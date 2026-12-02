package com.relic.backend.repository;

import com.relic.backend.entity.Task;
import com.relic.backend.entity.TaskPriority;
import com.relic.backend.entity.TaskStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.Collection;

public interface TaskRepository extends JpaRepository<Task, Long> {

    // "project" is fetched eagerly on every list query via the same named
    // attribute graph, rather than left LAZY and loaded one-by-one as each
    // TaskResponse reads task.getProject().getId()/getName() - without this,
    // a page of N tasks spanning distinct projects issues N extra SELECTs
    // (one per distinct project not already in the persistence context) on
    // top of the one that fetched the tasks themselves.
    @EntityGraph(attributePaths = "project")
    Page<Task> findByProjectId(Long projectId, Pageable pageable);

    @EntityGraph(attributePaths = "project")
    Page<Task> findByStatus(TaskStatus status, Pageable pageable);

    @EntityGraph(attributePaths = "project")
    Page<Task> findByPriority(TaskPriority priority, Pageable pageable);

    @EntityGraph(attributePaths = "project")
    Page<Task> findByProjectIdAndStatus(Long projectId, TaskStatus status, Pageable pageable);

    // The unfiltered "list everything" path (TaskServiceImpl.getAll with no
    // projectId/status given) goes through JpaRepository's own findAll(
    // Pageable), which has no query-method name for @EntityGraph to attach
    // to - it's overridden here instead so that path isn't left out of the
    // same fix.
    @Override
    @EntityGraph(attributePaths = "project")
    Page<Task> findAll(Pageable pageable);

    long countByProjectId(Long projectId);

    long countByProjectIdAndStatus(Long projectId, TaskStatus status);

    long countByProjectIdAndDueDateBeforeAndStatusNotIn(
            Long projectId, LocalDate date, Collection<TaskStatus> excludedStatuses);
}
