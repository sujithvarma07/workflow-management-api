package com.relic.backend.service;

import com.relic.backend.audit.AuditService;
import com.relic.backend.dto.ProjectRequest;
import com.relic.backend.entity.Project;
import com.relic.backend.entity.ProjectMember;
import com.relic.backend.entity.ProjectMemberRole;
import com.relic.backend.entity.ProjectStatus;
import com.relic.backend.entity.User;
import com.relic.backend.entity.UserRole;
import com.relic.backend.exception.DuplicateResourceException;
import com.relic.backend.repository.ProjectMemberRepository;
import com.relic.backend.repository.ProjectRepository;
import com.relic.backend.repository.UserRepository;
import com.relic.backend.service.impl.ProjectServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Covers two business rules in ProjectServiceImpl.create that aren't just
 * "a repository call": the case-insensitive duplicate-name check, and the
 * auto-OWNER-membership fix (a MANAGER/ADMIN who creates a project is added
 * as its OWNER member, since otherwise the ownership-based authorization
 * rule on membership management would leave a brand-new project's own
 * creator unable to manage it - see the javadoc in ProjectServiceImpl).
 */
@ExtendWith(MockitoExtension.class)
class ProjectServiceImplTest {

    @Mock
    private ProjectRepository projectRepository;
    @Mock
    private ProjectMemberRepository projectMemberRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private AuditService auditService;

    @InjectMocks
    private ProjectServiceImpl projectService;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void rejectsACaseInsensitiveDuplicateProjectName() {
        when(projectRepository.existsByNameIgnoreCase("Launch")).thenReturn(true);

        assertThatThrownBy(() -> projectService.create(new ProjectRequest("Launch", "desc", null)))
                .isInstanceOf(DuplicateResourceException.class);

        verify(projectRepository, never()).save(any());
    }

    @Test
    void addsTheAuthenticatedCreatorAsOwnerMember() {
        User creator = User.builder().id(1L).username("manager1").role(UserRole.MANAGER).build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("manager1", null, java.util.List.of()));

        when(projectRepository.existsByNameIgnoreCase("Launch")).thenReturn(false);
        when(projectRepository.save(any(Project.class))).thenAnswer(inv -> {
            Project p = inv.getArgument(0);
            p.setId(10L);
            return p;
        });
        when(userRepository.findByUsernameIgnoreCase("manager1")).thenReturn(Optional.of(creator));

        projectService.create(new ProjectRequest("Launch", "desc", ProjectStatus.PLANNING));

        ArgumentCaptor<ProjectMember> captor = ArgumentCaptor.forClass(ProjectMember.class);
        verify(projectMemberRepository).save(captor.capture());
        assertThat(captor.getValue().getRoleInProject()).isEqualTo(ProjectMemberRole.OWNER);
        assertThat(captor.getValue().getUser()).isEqualTo(creator);
    }

    @Test
    void addsNoMembershipWhenThereIsNoAuthenticatedUser() {
        // No Authentication set on the SecurityContext - SecurityUtils.
        // currentUsername() returns null for this, e.g. a job or seeder
        // creating a project outside an HTTP request.
        when(projectRepository.existsByNameIgnoreCase("Launch")).thenReturn(false);
        when(projectRepository.save(any(Project.class))).thenAnswer(inv -> inv.getArgument(0));

        projectService.create(new ProjectRequest("Launch", "desc", null));

        verify(projectMemberRepository, never()).save(any());
        verify(userRepository, never()).findByUsernameIgnoreCase(any());
    }
}
