package com.company.vapt.workbook;

import com.company.vapt.common.exception.ValidationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Bound physical records read, including blank rows and headers, before any filtering. */
@Component
public final class UploadRowLimit {
    public static final int DEFAULT = 1_048_576;
    private final int maxRows;

    public UploadRowLimit(@Value("${vapt.import.max-rows:${VAPT_MAX_UPLOAD_ROWS:1048576}}") int maxRows) {
        if (maxRows < 1) throw new IllegalArgumentException("vapt.import.max-rows must be positive");
        this.maxRows = maxRows;
    }

    public void check(long rows) {
        if (rows > maxRows) throw new Exceeded(maxRows);
    }

    public static final class Exceeded extends ValidationException {
        private Exceeded(int maxRows) {
            super("Upload exceeds the configured limit of " + maxRows + " rows including headers.");
        }
    }
}
