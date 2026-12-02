package com.relic.backend.service;

import com.relic.backend.audit.AuditService;
import com.relic.backend.dto.ApprovalDecisionRequest;
import com.relic.backend.dto.ApprovalRequest;
import com.relic.backend.dto.ApprovalResponse;
import com.relic.backend.entity.*;
import com.relic.backend.exception.InvalidStateTransitionException;
import com.relic.backend.messaging.TaskCompletedApplicationEvent;
import com.relic.backend.repository.ApprovalRepository;
import com.relic.backend.repository.AssignmentRepository;
import com.relic.backend.repository.TaskRepository;
import com.relic.backend.repository.UserRepository;
import com.relic.backend.service.impl.ApprovalServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Exercises the business rules that live in ApprovalServiceImpl, as opposed
 * to anything the database or HTTP layer would catch on its own: self-
 * approval being blocked, approval actually completing the task plus
 * publishing the completion event (and evicting the task cache entry for
 * that direct save, since it bypasses TaskServiceImpl - see the class
 * javadoc on both services), and ownership enforcement on who may request
 * an approval in the first place.
 */
@ExtendWith(MockitoExtension.class)
class ApprovalServiceImplTest {

    @Mock
    private ApprovalRepository approvalRepository;
    @Mock
    private TaskRepository taskRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private AssignmentRepository assignmentRepository;
    @Mock
    private AuditService auditService;
    @Mock
    private ApplicationEventPublisher applicationEventPublisher;
    @Mock
    private CacheManager cacheManager;
    @Mock
    private Cache tasksCache;

    @InjectMocks
    private ApprovalServiceImpl approvalService;

    private User requester;
    private Task task;
    private Approval pendingApproval;

    @BeforeEach
    void setUp() {
        requester = User.builder().id(1L).username("dev1").role(UserRole.DEVELOPER).build();

        Project project = Project.builder().id(10L).name("Launch").build();
        task = Task.builder().id(100L).project(project).title("Write docs").status(TaskStatus.IN_PROGRESS).build();

        pendingApproval = Approval.builder()
                .id(500L)
                .task(task)
                .requestedBy(requester)
                .status(ApprovalStatus.PENDING)
                .version(0L)
                .build();
    }

    @Test
    void approvingMovesTheTaskToDoneAndPublishesTheCompletionEventAndEvictsItsCacheEntry() {
        User approver = User.builder().id(2L).username("manager1").role(UserRole.MANAGER).build();

        when(approvalRepository.findById(500L)).thenReturn(Optional.of(pendingApproval));
        when(userRepository.findByUsernameIgnoreCase("manager1")).thenReturn(Optional.of(approver));
        when(approvalRepository.save(any(Approval.class))).thenAnswer(inv -> inv.getArgument(0));
        when(cacheManager.getCache("tasks")).thenReturn(tasksCache);

        ApprovalResponse response = approvalService.decide(
                500L, new ApprovalDecisionRequest(ApprovalStatus.APPROVED, "looks good"), "manager1");

        assertThat(response.status()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(task.getStatus()).isEqualTo(TaskStatus.DONE);
        verify(taskRepository).save(task);
        verify(applicationEventPublisher).publishEvent(any(TaskCompletedApplicationEvent.class));
        // The task was updated via taskRepository.save(task) directly, not
        // through TaskServiceImpl.update/updateStatus, so TaskServiceImpl's
        // own @CacheEvict never fires for this change - this is the manual
        // eviction that has to stand in for it.
        verify(tasksCache).evictIfPresent(100L);
    }

    @Test
    void rejectingLeavesTheTaskStatusUntouchedAndPublishesNoEvent() {
        User approver = User.builder().id(2L).username("manager1").role(UserRole.MANAGER).build();

        when(approvalRepository.findById(500L)).thenReturn(Optional.of(pendingApproval));
        when(userRepository.findByUsernameIgnoreCase("manager1")).thenReturn(Optional.of(approver));
        when(approvalRepository.save(any(Approval.class))).thenAnswer(inv -> inv.getArgument(0));

        approvalService.decide(
                500L, new ApprovalDecisionRequest(ApprovalStatus.REJECTED, "needs more work"), "manager1");

        assertThat(task.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
        verify(taskRepository, never()).save(any());
        verify(applicationEventPublisher, never()).publishEvent(any());
        verify(cacheManager, never()).getCache(anyString());
    }

    @Test
    void blocksTheRequesterFromDecidingTheirOwnApprovalRequest() {
        when(approvalRepository.findById(500L)).thenReturn(Optional.of(pendingApproval));
        when(userRepository.findByUsernameIgnoreCase("dev1")).thenReturn(Optional.of(requester));

        assertThatThrownBy(() -> approvalService.decide(
                500L, new ApprovalDecisionRequest(ApprovalStatus.APPROVED, null), "dev1"))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("cannot approve or reject your own request");

        verify(approvalRepository, never()).save(any());
        verify(applicationEventPublisher, never()).publishEvent(any());
    }

    @Test
    void aDeveloperNotActivelyAssignedToTheTaskCannotRequestItsApproval() {
        when(taskRepository.findById(100L)).thenReturn(Optional.of(task));
        when(userRepository.findByUsernameIgnoreCase("dev1")).thenReturn(Optional.of(requester));
        when(assignmentRepository.existsByTaskIdAndUserIdAndActiveTrue(100L, 1L)).thenReturn(false);

        assertThatThrownBy(() -> approvalService.requestApproval(100L, new ApprovalRequest(null), "dev1"))
                .isInstanceOf(AccessDeniedException.class);

        verify(approvalRepository, never()).save(any());
    }

    @Test
    void anAdminMayRequestApprovalWithoutBeingAssigned() {
        User admin = User.builder().id(3L).username("admin1").role(UserRole.ADMIN).build();

        when(taskRepository.findById(100L)).thenReturn(Optional.of(task));
        when(userRepository.findByUsernameIgnoreCase("admin1")).thenReturn(Optional.of(admin));
        when(approvalRepository.existsByTaskIdAndStatus(100L, ApprovalStatus.PENDING)).thenReturn(false);
        when(approvalRepository.save(any(Approval.class))).thenAnswer(inv -> inv.getArgument(0));

        approvalService.requestApproval(100L, new ApprovalRequest(null), "admin1");

        verify(assignmentRepository, never()).existsByTaskIdAndUserIdAndActiveTrue(any(), any());
        verify(approvalRepository).save(any(Approval.class));
    }
}
