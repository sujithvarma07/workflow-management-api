package com.relic.backend.service;

import com.relic.backend.audit.AuditService;
import com.relic.backend.dto.TaskStatusUpdateRequest;
import com.relic.backend.entity.*;
import com.relic.backend.exception.InvalidStateTransitionException;
import com.relic.backend.repository.ProjectRepository;
import com.relic.backend.repository.TaskRepository;
import com.relic.backend.service.impl.TaskServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Covers TaskServiceImpl.updateStatus's state-machine enforcement
 * (ALLOWED_TRANSITIONS) - the one piece of business logic in this class
 * that a controller-layer or repository-layer test wouldn't exercise on
 * its own, since it's pure in-memory branching, not a query or a
 * validation annotation.
 */
@ExtendWith(MockitoExtension.class)
class TaskServiceImplTest {

    @Mock
    private TaskRepository taskRepository;
    @Mock
    private ProjectRepository projectRepository;
    @Mock
    private AuditService auditService;

    @InjectMocks
    private TaskServiceImpl taskService;

    private Task task;

    @BeforeEach
    void setUp() {
        Project project = Project.builder().id(10L).name("Launch").build();
        task = Task.builder().id(100L).project(project).title("Write docs").status(TaskStatus.TODO).build();
    }

    @Test
    void movesFromTodoToInProgress() {
        when(taskRepository.findById(100L)).thenReturn(Optional.of(task));
        when(taskRepository.save(any(Task.class))).thenAnswer(inv -> inv.getArgument(0));

        var response = taskService.updateStatus(100L, new TaskStatusUpdateRequest(TaskStatus.IN_PROGRESS));

        assertThat(response.status()).isEqualTo(TaskStatus.IN_PROGRESS);
    }

    @Test
    void rejectsSkippingDirectlyFromTodoToDone() {
        when(taskRepository.findById(100L)).thenReturn(Optional.of(task));

        assertThatThrownBy(() -> taskService.updateStatus(100L, new TaskStatusUpdateRequest(TaskStatus.DONE)))
                .isInstanceOf(InvalidStateTransitionException.class);

        verify(taskRepository, never()).save(any());
    }

    @ParameterizedTest
    @EnumSource(value = TaskStatus.class, names = {"TODO", "IN_PROGRESS", "BLOCKED"})
    void rejectsAnyTransitionOutOfTheTerminalDoneState(TaskStatus attemptedTarget) {
        task.setStatus(TaskStatus.DONE);
        when(taskRepository.findById(100L)).thenReturn(Optional.of(task));

        assertThatThrownBy(() -> taskService.updateStatus(100L, new TaskStatusUpdateRequest(attemptedTarget)))
                .isInstanceOf(InvalidStateTransitionException.class);
    }

    @Test
    void movingToTheSameStatusIsANoOpRatherThanAnError() {
        when(taskRepository.findById(100L)).thenReturn(Optional.of(task));

        var response = taskService.updateStatus(100L, new TaskStatusUpdateRequest(TaskStatus.TODO));

        assertThat(response.status()).isEqualTo(TaskStatus.TODO);
        verify(taskRepository, never()).save(any());
        verify(auditService, never()).success(any(), any(), any(), any(), any());
    }

    @Test
    void blockedCanReturnToInProgressButNotDirectlyToDone() {
        task.setStatus(TaskStatus.BLOCKED);
        when(taskRepository.findById(100L)).thenReturn(Optional.of(task));
        when(taskRepository.save(any(Task.class))).thenAnswer(inv -> inv.getArgument(0));

        var response = taskService.updateStatus(100L, new TaskStatusUpdateRequest(TaskStatus.IN_PROGRESS));
        assertThat(response.status()).isEqualTo(TaskStatus.IN_PROGRESS);

        task.setStatus(TaskStatus.BLOCKED);
        assertThatThrownBy(() -> taskService.updateStatus(100L, new TaskStatusUpdateRequest(TaskStatus.DONE)))
                .isInstanceOf(InvalidStateTransitionException.class);
    }
}
