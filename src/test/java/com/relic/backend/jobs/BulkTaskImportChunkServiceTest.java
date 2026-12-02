package com.relic.backend.jobs;

import com.relic.backend.dto.BulkTaskImportItem;
import com.relic.backend.dto.TaskRequest;
import com.relic.backend.entity.Job;
import com.relic.backend.entity.JobStatus;
import com.relic.backend.entity.TaskPriority;
import com.relic.backend.jobs.impl.BulkTaskImportChunkService;
import com.relic.backend.repository.JobRepository;
import com.relic.backend.service.TaskService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Covers the partial-failure tolerance that's the whole point of chunked
 * bulk import: one bad item in a chunk must not stop the rest of the chunk
 * from being processed, and the job's final status/counts must reflect
 * exactly how many items actually succeeded versus failed.
 */
@ExtendWith(MockitoExtension.class)
class BulkTaskImportChunkServiceTest {

    @Mock
    private JobRepository jobRepository;
    @Mock
    private TaskService taskService;

    @InjectMocks
    private BulkTaskImportChunkService chunkService;

    @Test
    void oneFailingItemDoesNotStopTheRestOfTheChunkFromBeingProcessed() {
        BulkTaskImportItem good1 = new BulkTaskImportItem("Task A", null, TaskPriority.MEDIUM, null);
        BulkTaskImportItem bad = new BulkTaskImportItem("Task B", null, TaskPriority.MEDIUM, null);
        BulkTaskImportItem good2 = new BulkTaskImportItem("Task C", null, TaskPriority.MEDIUM, null);

        when(taskService.create(argThat(r -> r != null && "Task A".equals(r.title()))))
                .thenReturn(null);
        when(taskService.create(argThat(r -> r != null && "Task B".equals(r.title()))))
                .thenThrow(new RuntimeException("db constraint violated"));
        when(taskService.create(argThat(r -> r != null && "Task C".equals(r.title()))))
                .thenReturn(null);

        BulkTaskImportChunkService.ChunkResult result =
                chunkService.processChunk(10L, List.of(good1, bad, good2), 0);

        assertThat(result.successCount()).isEqualTo(2);
        assertThat(result.errors()).hasSize(1);
        assertThat(result.errors().get(0)).contains("item 1").contains("Task B");
        verify(taskService, times(3)).create(any(TaskRequest.class));
    }

    @Test
    void finishMarksTheJobCompletedWithErrorsWhenAnyItemFailed() {
        Job job = Job.builder().id(1L).build();
        when(jobRepository.findById(1L)).thenReturn(Optional.of(job));
        when(jobRepository.save(any(Job.class))).thenAnswer(inv -> inv.getArgument(0));

        chunkService.finish(1L, 3, 2, List.of("item 1 (\"Task B\"): db constraint violated"));

        ArgumentCaptor<Job> captor = ArgumentCaptor.forClass(Job.class);
        verify(jobRepository).save(captor.capture());
        Job saved = captor.getValue();
        assertThat(saved.getStatus()).isEqualTo(JobStatus.COMPLETED_WITH_ERRORS);
        assertThat(saved.getSuccessCount()).isEqualTo(2);
        assertThat(saved.getFailureCount()).isEqualTo(1);
        assertThat(saved.getErrorDetails()).contains("Task B");
    }

    @Test
    void finishMarksTheJobCompletedWhenEverythingSucceeded() {
        Job job = Job.builder().id(2L).build();
        when(jobRepository.findById(2L)).thenReturn(Optional.of(job));
        when(jobRepository.save(any(Job.class))).thenAnswer(inv -> inv.getArgument(0));

        chunkService.finish(2L, 5, 5, List.of());

        ArgumentCaptor<Job> captor = ArgumentCaptor.forClass(Job.class);
        verify(jobRepository).save(captor.capture());
        Job saved = captor.getValue();
        assertThat(saved.getStatus()).isEqualTo(JobStatus.COMPLETED);
        assertThat(saved.getFailureCount()).isZero();
        assertThat(saved.getErrorDetails()).isNull();
    }
}
