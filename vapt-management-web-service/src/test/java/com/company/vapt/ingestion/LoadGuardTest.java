package com.company.vapt.ingestion;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LoadGuardTest {
    @Test void rejectsFailedRequestsEvenWhenMostResponsesAreFast() {
        var ok = new UploadApiLoad.Sample(0,200,500_000);
        for (int status : List.of(0,403,500)) {
            assertThrows(AssertionError.class,()->UploadApiLoad.assertHealthy("import",
                    List.of(ok,new UploadApiLoad.Sample(1,status,10_000))));
        }
    }

    @Test void slowDataCannotHideBehindFastSessionChecks() {
        var fast = new UploadApiLoad.Sample(0,200,500_000);
        var slow = new UploadApiLoad.Sample(1,200,2_000_000_000L);
        assertThrows(AssertionError.class,()->UploadApiLoad.assertHealthy("import",List.of(fast,slow)));
        assertThrows(AssertionError.class,()->UploadApiLoad.assertHealthy("published",List.of(fast)));
    }
}
