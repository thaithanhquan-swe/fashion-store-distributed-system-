package com.fashionstore.backend.service;

import com.fashionstore.backend.service.SiteService.JobActivity;
import com.fashionstore.backend.service.SiteService.Session;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SiteServiceTest {

    @Test
    void sessionCompletionHelpers_distinguishRunningCompletedAndFailed() {
        LocalDateTime t = LocalDateTime.of(2026, 12, 12, 14, 0, 0);
        Session starting = new Session(10, 1, t, t, 0, 0, 0, "Starting");
        Session inProgress = new Session(10, 3, t, t.plusSeconds(1), 1, 1, 0, "Uploading");
        Session retrying = new Session(10, 5, t, t.plusSeconds(2), 2, 0, 0, "Retrying");
        Session succeeded = new Session(10, 2, t, t.plusSeconds(3), 3, 2, 1, "Succeeded");
        Session idle = new Session(10, 4, t, t.plusSeconds(3), 3, 2, 0, "Idle");
        Session failed = new Session(10, 6, t, t.plusSeconds(3), 3, 0, 0, "Failed");

        assertFalse(SiteService.isSessionCompleted(starting));
        assertFalse(SiteService.isSessionCompleted(inProgress));
        assertFalse(SiteService.isSessionCompleted(retrying));
        assertFalse(SiteService.isSessionCompleted(failed));
        assertTrue(SiteService.isSessionCompleted(succeeded));
        assertTrue(SiteService.isSessionCompleted(idle));

        assertTrue(SiteService.isSessionFailed(failed));
        assertFalse(SiteService.isSessionFailed(succeeded));
        assertEquals(3, SiteService.sessionRecords(succeeded));
    }

    @Test
    void hasNewCompletedJobRun_detectsNewRunAfterBaseline() {
        LocalDateTime t0 = LocalDateTime.of(2026, 12, 12, 14, 0, 0);
        JobActivity before = new JobActivity(t0, t0.plusSeconds(2));

        assertFalse(SiteService.hasNewCompletedJobRun(before, before));
        assertFalse(SiteService.hasNewCompletedJobRun(before, new JobActivity(t0.plusSeconds(5), null)));
        assertTrue(new JobActivity(t0.plusSeconds(5), null).running());
        assertFalse(before.running());

        JobActivity completedNewStart = new JobActivity(t0.plusSeconds(5), t0.plusSeconds(8));
        assertTrue(SiteService.hasNewCompletedJobRun(before, completedNewStart));

        JobActivity completedSameSecondStart = new JobActivity(t0, t0.plusSeconds(4));
        assertTrue(SiteService.hasNewCompletedJobRun(before, completedSameSecondStart));

        assertTrue(SiteService.hasNewCompletedJobRun(null, completedNewStart));
        assertTrue(SiteService.hasNewCompletedJobRun(new JobActivity(null, null), completedNewStart));
    }
}
