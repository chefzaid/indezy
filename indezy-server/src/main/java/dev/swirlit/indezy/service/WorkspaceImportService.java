package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.WorkspaceImportFile;
import dev.swirlit.indezy.dto.WorkspaceImportReport;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Brings an Indezy account export into a workspace: its sources, clients and ESNs, contacts, seasons, opportunities with
 * their interview steps, and journal notes. A record the workspace already holds (same name, case and accents aside; a
 * contact by email, else by name at the same company; an opportunity by role, client and start date) is a duplicate and
 * stays as it is, the imported records that point at it pointing at the existing one. A record that breaks the API's
 * rules, or points at a record the file does not hold, is left out with why. The preview runs the same matching without
 * writing anything, and an import writes everything or, on an unexpected failure, nothing.
 */
@Service
@RequiredArgsConstructor
public class WorkspaceImportService {

    /** Maximum size of an uploaded workspace export JSON file (20 MB). */
    public static final int MAX_BYTES = 20 * 1024 * 1024;

    private final ImportWriters writers;
    private final ImportExtendedWriters extendedWriters;
    private final ImportWorkspaceIndex index;
    private final Validator validator;
    private final JsonMapper jsonMapper;
    private Transactions transactions = Transactions.inline();

    @Autowired(required = false)
    void setTransactions(Transactions transactions) {
        if (transactions != null) {
            this.transactions = transactions;
        }
    }

    public WorkspaceImportReport preview(Long freelanceId, byte[] file) {
        WorkspaceImportFile parsed = read(file);
        return transactions.read(() -> new WorkspaceImportRun(freelanceId, index.of(freelanceId), validator, null, extendedWriters).run(parsed));
    }

    public WorkspaceImportReport apply(Long freelanceId, byte[] file) {
        WorkspaceImportFile parsed = read(file);
        return transactions.write(() -> new WorkspaceImportRun(freelanceId, index.of(freelanceId), validator, writers, extendedWriters).run(parsed));
    }

    WorkspaceImportFile read(byte[] file) {
        WorkspaceImportFile parsed;
        try {
            // Read as before Jackson 3: fields an older or newer export holds and the import does not are skipped, a
            // checklist item's null done reads as false, and whatever follows the export's object is ignored.
            parsed = jsonMapper.readerFor(WorkspaceImportFile.class)
                .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .readValue(file);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("The file is not an Indezy export", e);
        }
        if (parsed == null || parsed.isEmpty()) {
            throw new IllegalArgumentException("The file holds nothing an import can bring in");
        }
        return parsed;
    }
}
