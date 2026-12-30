package dev.swirlit.indezy.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import dev.swirlit.indezy.dto.BillingIdentityDto;
import dev.swirlit.indezy.dto.CareerDtos;
import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.dto.InvoiceDtos;
import dev.swirlit.indezy.dto.PurchaseOrderDtos;
import dev.swirlit.indezy.dto.QuoteDtos;
import dev.swirlit.indezy.dto.TestimonialDtos;
import dev.swirlit.indezy.dto.WorkspaceImportFile;
import dev.swirlit.indezy.dto.WorkspaceImportReport;
import dev.swirlit.indezy.dto.WorkspaceImportReport.Kind;
import dev.swirlit.indezy.model.enums.TestimonialStatus;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkspaceExtendedImportRunTest {

    @Mock
    private BillingIdentityService billing;
    @Mock
    private InvoiceService invoices;
    @Mock
    private QuoteService quotes;
    @Mock
    private ExpenseService expenses;
    @Mock
    private ActivityReportService activityReports;
    @Mock
    private PurchaseOrderService purchaseOrders;
    @Mock
    private ContactInteractionService contactInteractions;
    @Mock
    private ContactRelationService contactRelations;
    @Mock
    private CareerService career;
    @Mock
    private TrainingService trainings;
    @Mock
    private CvProfileService cvProfiles;
    @Mock
    private TestimonialService testimonials;
    @Mock
    private EmailTemplateService emailTemplates;
    @Mock
    private PipelineTemplateService pipelineTemplates;
    @Mock
    private SavedOfferSearchService offerSearches;
    @Mock
    private ImportExtendedWriters writers;

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @BeforeEach
    void setUp() throws Exception {
        lenient().when(writers.getBilling()).thenReturn(billing);
        lenient().when(writers.getInvoices()).thenReturn(invoices);
        lenient().when(writers.getQuotes()).thenReturn(quotes);
        lenient().when(writers.getExpenses()).thenReturn(expenses);
        lenient().when(writers.getActivityReports()).thenReturn(activityReports);
        lenient().when(writers.getPurchaseOrders()).thenReturn(purchaseOrders);
        lenient().when(writers.getContactInteractions()).thenReturn(contactInteractions);
        lenient().when(writers.getContactRelations()).thenReturn(contactRelations);
        lenient().when(writers.getCareer()).thenReturn(career);
        lenient().when(writers.getTrainings()).thenReturn(trainings);
        lenient().when(writers.getCvProfiles()).thenReturn(cvProfiles);
        lenient().when(writers.getTestimonials()).thenReturn(testimonials);
        lenient().when(writers.getEmailTemplates()).thenReturn(emailTemplates);
        lenient().when(writers.getPipelineTemplates()).thenReturn(pipelineTemplates);
        lenient().when(writers.getOfferSearches()).thenReturn(offerSearches);
        lenient().when(writers.userIdFor(1L)).thenReturn(99L);

        lenient().when(billing.get(1L)).thenReturn(read("{}", BillingIdentityDto.class));
        lenient().when(invoices.list(1L)).thenReturn(List.of());
        lenient().when(quotes.list(1L)).thenReturn(List.of());
        lenient().when(expenses.list(1L, null)).thenReturn(List.of());
        lenient().when(activityReports.findByFreelanceId(1L)).thenReturn(List.of());
        lenient().when(purchaseOrders.export(1L)).thenReturn(List.of());
        lenient().when(contactInteractions.export(1L)).thenReturn(List.of());
        lenient().when(contactRelations.export(1L)).thenReturn(List.of());
        lenient().when(career.experiences(1L)).thenReturn(List.of());
        lenient().when(career.educations(1L)).thenReturn(List.of());
        lenient().when(trainings.list(1L)).thenReturn(List.of());
        lenient().when(cvProfiles.list(1L)).thenReturn(List.of());
        lenient().when(testimonials.list(1L)).thenReturn(List.of());
        lenient().when(emailTemplates.list(1L)).thenReturn(List.of());
        lenient().when(pipelineTemplates.list(1L)).thenReturn(List.of());
        lenient().when(offerSearches.export(1L)).thenReturn(List.of());
    }

    private <T> T read(String json, Class<T> type) throws Exception {
        return mapper.readValue(json, type);
    }

    private Map<Kind, WorkspaceImportReport.Section> byKind(List<WorkspaceImportReport.Section> sections) {
        return sections.stream().collect(java.util.stream.Collectors.toMap(WorkspaceImportReport.Section::kind, s -> s));
    }

    @Test
    void returnsEmptyWhenWritersAreNull() throws Exception {
        WorkspaceImportFile file = read("{}", WorkspaceImportFile.class);
        var run = new WorkspaceExtendedImportRun(1L, null, validator, true, Map.of(), Map.of(), Map.of());
        assertThat(run.run(file)).isEmpty();
    }

    private static final String FULL_IMPORT_JSON = """
        {
          "billing": {
            "legalName": "Acme SASU",
            "siret": "12345678901234",
            "iban": "FR7630006000011234567890189",
            "bic": "BNPAFRPP"
          },
          "invoices": [
            {
              "kind": "INVOICE",
              "number": "F2026-0001",
              "clientId": 10,
              "projectId": 20,
              "periodStart": "2026-01-01",
              "periodEnd": "2026-01-31",
              "language": "FR",
              "notes": "Merci",
              "lines": [{"description": "Dev Java", "quantity": 20, "unitPrice": 650, "vatRate": 20}],
              "currency": "EUR",
              "exchangeRate": 1,
              "vatTreatment": "STANDARD_FR"
            },
            {
              "kind": "CREDIT_NOTE",
              "number": "A2026-0001",
              "clientId": 10,
              "lines": [{"description": "Avoir", "quantity": 1, "unitPrice": 100, "vatRate": 20}]
            },
            {
              "kind": "INVOICE",
              "number": "F2026-0002",
              "clientId": 999,
              "lines": [{"description": "Missing client", "quantity": 1, "unitPrice": 100, "vatRate": 20}]
            },
            {
              "kind": "INVOICE",
              "number": "F2026-0001",
              "clientId": 10,
              "lines": [{"description": "Dup number", "quantity": 1, "unitPrice": 100, "vatRate": 20}]
            },
            {
              "kind": "INVOICE",
              "clientName": "NoLines",
              "clientId": 10,
              "lines": []
            }
          ],
          "quotes": [
            {
              "number": "D2026-0001",
              "clientId": 10,
              "projectId": 20,
              "language": "EN",
              "validityDays": 30,
              "depositPercent": 30,
              "notes": "Devis",
              "lines": [{"description": "Audit", "quantity": 5, "unitPrice": 700, "vatRate": 20}],
              "currency": "EUR"
            },
            {
              "number": "D2026-0002",
              "clientId": 999,
              "validityDays": 0,
              "lines": [{"description": "Missing", "quantity": 1, "unitPrice": 100, "vatRate": 20}]
            },
            {
              "number": "D2026-0001",
              "clientId": 10,
              "validityDays": 30,
              "lines": [{"description": "Dup", "quantity": 1, "unitPrice": 100, "vatRate": 20}]
            },
            {
              "clientName": "BadQuote",
              "clientId": 10,
              "validityDays": 0,
              "lines": []
            }
          ],
          "expenses": [
            {
              "spentOn": "2026-02-10",
              "label": "Train Paris-Lyon",
              "category": "TRAVEL",
              "amount": 120.00,
              "vat": 0,
              "vatRate": 0,
              "projectId": 20,
              "rebillable": true
            },
            {
              "spentOn": "2026-02-10",
              "label": "Train Paris-Lyon",
              "category": "TRAVEL",
              "amount": 120.00
            },
            {
              "category": "TRAVEL",
              "amount": -5
            }
          ],
          "activityReports": [
            {"projectId": 20, "year": 2026, "month": 1, "comment": "OK", "days": []},
            {"projectId": 999, "year": 2026, "month": 1},
            {"projectId": 20, "year": 1990, "month": 13},
            {"projectId": 20, "year": 2026, "month": 1}
          ],
          "purchaseOrders": [
            {
              "projectId": 20,
              "number": "PO-100",
              "periodStart": "2026-01-01",
              "periodEnd": "2026-06-30",
              "dayCeiling": 60,
              "amountCeiling": 39000,
              "notes": "Initial",
              "amendments": [
                {"number": "PO-100-A1", "periodEnd": "2026-09-30", "dayCeiling": 20, "notes": "Ext"},
                {"number": "", "notes": "Invalid"}
              ]
            },
            {"projectId": 999, "number": "PO-MISS", "amendments": []},
            {"projectId": 20, "number": "PO-100", "amendments": []},
            {"projectId": 20, "number": "", "amendments": []}
          ],
          "contactInteractions": [
            {
              "contactId": 30,
              "projectId": 20,
              "occurredOn": "2026-01-15",
              "channel": "PHONE",
              "direction": "OUTGOING",
              "replied": true,
              "summary": "Intro call"
            },
            {
              "contactId": 999,
              "occurredOn": "2026-01-15",
              "channel": "PHONE",
              "direction": "OUTGOING"
            },
            {
              "contactId": 30,
              "occurredOn": "2026-01-15",
              "channel": "PHONE",
              "direction": "OUTGOING",
              "summary": "Intro call"
            },
            {
              "contactId": 30
            }
          ],
          "contactRelations": [
            {"contactId": 30, "otherId": 31, "otherName": "Bob", "note": "Colleagues"},
            {"contactId": 30, "otherId": 30, "otherName": "Self"},
            {"contactId": 30, "otherId": 999, "otherName": "Missing"},
            {"contactId": 31, "otherId": 30, "otherName": "Dup"}
          ],
          "experiences": [
            {
              "id": 40,
              "employer": "BigCorp",
              "title": "Lead Dev",
              "startsOn": "2022-01-01",
              "endsOn": "2025-12-31",
              "description": "Backend",
              "stack": "Java",
              "shownPublicly": true
            },
            {"id": 41, "employer": "BigCorp", "title": "Lead Dev", "startsOn": "2022-01-01"},
            {"employer": "", "title": ""}
          ],
          "educations": [
            {"school": "EPITA", "degree": "Master", "startYear": 2014, "endYear": 2019, "shownPublicly": true},
            {"school": "EPITA", "degree": "Master", "startYear": 2014, "endYear": 2019},
            {"school": "", "degree": ""}
          ],
          "trainings": [
            {"title": "CKA", "provider": "Linux Foundation", "startsOn": "2025-05-01", "hours": 35, "cost": 500},
            {"title": "CKA", "provider": "Linux Foundation", "startsOn": "2025-05-01"},
            {"title": ""}
          ],
          "cvProfiles": [
            {
              "name": "Java Architect",
              "isDefault": true,
              "language": "FR",
              "headline": "Lead Java",
              "summary": "10 ans",
              "skills": ["Java"],
              "missions": [{"id": 20, "text": "Mission A"}, {"id": 999, "text": "Unmapped"}],
              "positions": [{"id": 40, "text": "Pos A"}],
              "archived": false
            },
            {
              "name": "Legacy Archived",
              "isDefault": false,
              "language": "EN",
              "archived": true
            },
            {"name": "Java Architect"},
            {"name": ""}
          ],
          "testimonials": [
            {"authorName": "Alice", "authorTitle": "CTO", "text": "Great architectural work delivered cleanly on time!", "status": "APPROVED"},
            {"authorName": "Bob", "authorTitle": "PM", "text": "Solid delivery across the whole migration project.", "status": "RECEIVED"},
            {"authorName": "Skip", "text": "Waiting for approval from client", "status": "REQUESTED"},
            {"authorName": "Alice", "text": "Great architectural work delivered cleanly on time!", "status": "APPROVED"},
            {"authorName": "Short", "text": "Too short", "status": "APPROVED"}
          ],
          "emailTemplates": [
            {"name": "Follow-up", "subject": "Hello", "body": "Checking in"},
            {"name": "Follow-up", "subject": "Hello", "body": "Checking in"},
            {"name": "", "subject": "", "body": ""}
          ],
          "pipelineTemplates": [
            {"name": "Standard", "steps": [{"title": "Intro", "checklist": ["Ask TJM"]}]},
            {"name": "Standard", "steps": []},
            {"name": "", "steps": []}
          ],
          "offerSearches": [
            {"name": "Java Paris", "filters": {"q": "Java"}},
            {"name": "Java Paris", "filters": {}},
            {"name": ""}
          ]
        }
        """;

    @Test
    void importsAllSixteenSectionsInDryRunAndApplyModes() throws Exception {
        WorkspaceImportFile file = read(FULL_IMPORT_JSON, WorkspaceImportFile.class);
        Map<Long, Long> clientIds = Map.of(10L, 100L);
        Map<Long, Long> contactIds = Map.of(30L, 300L, 31L, 301L);
        Map<Long, Long> projectIds = Map.of(20L, 200L);

        // 1. Dry-run mode (apply = false) should validate & count without calling writers
        var dryRun = new WorkspaceExtendedImportRun(1L, writers, validator, false, clientIds, contactIds, projectIds);
        Map<Kind, WorkspaceImportReport.Section> dry = byKind(dryRun.run(file));
        assertThat(dry.get(Kind.BILLING).added()).isEqualTo(1);
        assertThat(dry.get(Kind.INVOICES).added()).isEqualTo(1);
        assertThat(dry.get(Kind.INVOICES).duplicates()).isEqualTo(1);
        assertThat(dry.get(Kind.INVOICES).invalid()).isEqualTo(3);
        assertThat(dry.get(Kind.QUOTES).added()).isEqualTo(1);
        assertThat(dry.get(Kind.QUOTES).duplicates()).isEqualTo(1);
        assertThat(dry.get(Kind.QUOTES).invalid()).isEqualTo(2);
        assertThat(dry.get(Kind.EXPENSES).added()).isEqualTo(1);
        assertThat(dry.get(Kind.EXPENSES).duplicates()).isEqualTo(1);
        assertThat(dry.get(Kind.EXPENSES).invalid()).isEqualTo(1);
        assertThat(dry.get(Kind.ACTIVITY_REPORTS).added()).isEqualTo(1);
        assertThat(dry.get(Kind.ACTIVITY_REPORTS).duplicates()).isEqualTo(1);
        assertThat(dry.get(Kind.ACTIVITY_REPORTS).invalid()).isEqualTo(2);
        assertThat(dry.get(Kind.PURCHASE_ORDERS).added()).isEqualTo(1);
        assertThat(dry.get(Kind.PURCHASE_ORDERS).duplicates()).isEqualTo(1);
        assertThat(dry.get(Kind.PURCHASE_ORDERS).invalid()).isEqualTo(2);
        assertThat(dry.get(Kind.CONTACT_INTERACTIONS).added()).isEqualTo(1);
        assertThat(dry.get(Kind.CONTACT_INTERACTIONS).duplicates()).isEqualTo(1);
        assertThat(dry.get(Kind.CONTACT_INTERACTIONS).invalid()).isEqualTo(2);
        assertThat(dry.get(Kind.CONTACT_RELATIONS).added()).isEqualTo(1);
        assertThat(dry.get(Kind.CONTACT_RELATIONS).duplicates()).isEqualTo(1);
        assertThat(dry.get(Kind.CONTACT_RELATIONS).invalid()).isEqualTo(2);
        assertThat(dry.get(Kind.EXPERIENCES).added()).isEqualTo(1);
        assertThat(dry.get(Kind.EDUCATIONS).added()).isEqualTo(1);
        assertThat(dry.get(Kind.TRAININGS).added()).isEqualTo(1);
        assertThat(dry.get(Kind.CV_PROFILES).added()).isEqualTo(2);
        assertThat(dry.get(Kind.TESTIMONIALS).added()).isEqualTo(2);
        assertThat(dry.get(Kind.EMAIL_TEMPLATES).added()).isEqualTo(1);
        assertThat(dry.get(Kind.PIPELINE_TEMPLATES).added()).isEqualTo(1);
        assertThat(dry.get(Kind.OFFER_SEARCHES).added()).isEqualTo(1);
        verify(billing, never()).importIdentity(anyLong(), any());
        verify(invoices, never()).create(anyLong(), any());

        // 2. Apply mode (apply = true) writes every valid record and remaps linked entities
        when(purchaseOrders.create(eq(1L), eq(200L), any()))
            .thenReturn(read("{\"id\":500,\"projectId\":200,\"number\":\"PO-100\",\"amendments\":[]}", PurchaseOrderDtos.Order.class));
        when(career.createExperience(eq(1L), any()))
            .thenReturn(read("{\"id\":400,\"employer\":\"BigCorp\",\"title\":\"Lead Dev\"}", CareerDtos.Experience.class));
        when(cvProfiles.create(eq(99L), eq(1L), any()))
            .thenReturn(read("{\"id\":601,\"name\":\"Java Architect\"}", CvProfileDtos.Profile.class))
            .thenReturn(read("{\"id\":602,\"name\":\"Legacy Archived\"}", CvProfileDtos.Profile.class));
        when(testimonials.importRecommendation(eq(1L), any()))
            .thenReturn(read("{\"id\":701,\"authorName\":\"Alice\",\"text\":\"Great architectural work delivered cleanly on time!\"}", TestimonialDtos.Testimonial.class))
            .thenReturn(read("{\"id\":702,\"authorName\":\"Bob\",\"text\":\"Solid delivery across the whole migration project.\"}", TestimonialDtos.Testimonial.class));

        var applyRun = new WorkspaceExtendedImportRun(1L, writers, validator, true, clientIds, contactIds, projectIds);
        Map<Kind, WorkspaceImportReport.Section> applied = byKind(applyRun.run(file));
        assertThat(applied.get(Kind.CV_PROFILES).added()).isEqualTo(2);

        verify(billing).importIdentity(eq(1L), any());
        verify(invoices).create(eq(1L), any());
        verify(quotes).create(eq(1L), any());
        verify(expenses).importExported(eq(1L), any(), eq(200L));
        verify(activityReports).saveReport(eq(200L), eq(YearMonth.of(2026, 1)), any());
        verify(purchaseOrders, times(2)).create(eq(1L), eq(200L), any());
        verify(contactInteractions).create(eq(300L), any());
        verify(contactRelations).link(eq(300L), any());
        verify(career).createExperience(eq(1L), any());
        verify(career).createEducation(eq(1L), any());
        verify(trainings).create(eq(1L), any());
        verify(cvProfiles).archive(1L, 602L, true);
        verify(cvProfiles).makeDefault(1L, 601L);
        verify(cvProfiles).reorder(1L, List.of(601L, 602L));
        verify(testimonials).setStatus(1L, 701L, TestimonialStatus.APPROVED);
        verify(emailTemplates).create(eq(1L), any());
        verify(pipelineTemplates).createFromSteps(eq(1L), any());
        verify(offerSearches).create(eq(1L), any());
    }

    @Test
    void handlesBillingDuplicatesInvalidIbanExistingRecordsAndCvLimits() throws Exception {
        // Existing billing identity -> duplicate
        when(billing.get(1L)).thenReturn(read("{\"legalName\":\"Already Set\"}", BillingIdentityDto.class));
        // Existing invoice & quote & experience & CV profiles at limit
        when(invoices.list(1L)).thenReturn(List.of(read(
            "{\"number\":\"F-1\",\"clientId\":100,\"periodStart\":\"2026-01-01\",\"periodEnd\":\"2026-01-31\"," +
                "\"lines\":[{\"description\":\"Dev\",\"quantity\":1,\"unitPrice\":500}]}", InvoiceDtos.Invoice.class)));
        when(quotes.list(1L)).thenReturn(List.of(read(
            "{\"number\":\"D-1\",\"clientId\":100,\"validityDays\":30," +
                "\"lines\":[{\"description\":\"Dev\",\"quantity\":1,\"unitPrice\":500}]}", QuoteDtos.Quote.class)));
        when(career.experiences(1L)).thenReturn(List.of(read(
            "{\"id\":888,\"employer\":\"OldCo\",\"title\":\"Dev\",\"startsOn\":\"2020-01-01\"}", CareerDtos.Experience.class)));

        List<CvProfileDtos.Profile> twentyProfiles = java.util.stream.IntStream.range(0, CvProfileService.PROFILES_MAX)
            .mapToObj(i -> {
                try {
                    return read("{\"id\":" + (i + 1) + ",\"name\":\"CV " + i + "\",\"archived\":false}", CvProfileDtos.Profile.class);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }).toList();
        when(cvProfiles.list(1L)).thenReturn(twentyProfiles);

        String json = """
            {
              "billing": {"legalName": "New SAS"},
              "experiences": [{"id": 1, "employer": "OldCo", "title": "Dev", "startsOn": "2020-01-01"}],
              "cvProfiles": [{"name": "Overflow CV"}]
            }
            """;
        var run = new WorkspaceExtendedImportRun(1L, writers, validator, false, Map.of(10L, 100L), Map.of(), Map.of());
        Map<Kind, WorkspaceImportReport.Section> result = byKind(run.run(read(json, WorkspaceImportFile.class)));
        assertThat(result.get(Kind.BILLING).duplicates()).isEqualTo(1);
        assertThat(result.get(Kind.EXPERIENCES).duplicates()).isEqualTo(1);
        assertThat(result.get(Kind.CV_PROFILES).invalid()).isEqualTo(1);

        // Invalid IBAN and missing userId for CV profiles
        when(billing.get(1L)).thenReturn(read("{}", BillingIdentityDto.class));
        when(writers.userIdFor(1L)).thenReturn(null);
        String badJson = """
            {
              "billing": {"siret": "12345678901234", "iban": "NOT-AN-IBAN"},
              "cvProfiles": [{"name": "No User CV"}]
            }
            """;
        Map<Kind, WorkspaceImportReport.Section> bad = byKind(run.run(read(badJson, WorkspaceImportFile.class)));
        assertThat(bad.get(Kind.BILLING).invalid()).isEqualTo(1);
        assertThat(bad.get(Kind.CV_PROFILES).invalid()).isEqualTo(1);
    }

    @Test
    void previewWithMultiplePendingParentsDoesNotCollideIdsOrRejectNewContactRelations() throws Exception {
        String json = """
            {
              "invoices": [
                {"kind": "INVOICE", "clientId": 10, "periodStart": "2026-01-01", "periodEnd": "2026-01-31",
                  "lines": [{"description": "Dev", "quantity": 10, "unitPrice": 600, "vatRate": 20}]},
                {"kind": "INVOICE", "clientId": 11, "periodStart": "2026-01-01", "periodEnd": "2026-01-31",
                  "lines": [{"description": "Dev", "quantity": 10, "unitPrice": 600, "vatRate": 20}]}
              ],
              "quotes": [
                {"clientId": 10, "validityDays": 30, "lines": [{"description": "Audit", "quantity": 5, "unitPrice": 700, "vatRate": 20}]},
                {"clientId": 11, "validityDays": 30, "lines": [{"description": "Audit", "quantity": 5, "unitPrice": 700, "vatRate": 20}]}
              ],
              "activityReports": [
                {"projectId": 20, "year": 2026, "month": 1, "days": []},
                {"projectId": 21, "year": 2026, "month": 1, "days": []}
              ],
              "purchaseOrders": [
                {"projectId": 20, "number": "PO-1", "amendments": []},
                {"projectId": 21, "number": "PO-1", "amendments": []}
              ],
              "contactInteractions": [
                {"contactId": 30, "occurredOn": "2026-01-15", "channel": "PHONE", "direction": "OUTGOING", "summary": "Hello"},
                {"contactId": 31, "occurredOn": "2026-01-15", "channel": "PHONE", "direction": "OUTGOING", "summary": "Hello"}
              ],
              "contactRelations": [
                {"contactId": 30, "otherId": 31, "otherName": "Bob", "note": "Peers"},
                {"contactId": 31, "otherId": 30, "otherName": "Alice", "note": "Dup reverse"},
                {"contactId": 30, "otherId": 32, "otherName": "Carol", "note": "Second pair"},
                {"contactId": 30, "otherId": 30, "otherName": "Self"}
              ]
            }
            """;
        long pending = WorkspaceImportRun.PENDING;
        var preview = new WorkspaceExtendedImportRun(1L, writers, validator, false,
            Map.of(10L, pending, 11L, pending),
            Map.of(30L, pending, 31L, pending, 32L, pending),
            Map.of(20L, pending, 21L, pending));
        Map<Kind, WorkspaceImportReport.Section> result = byKind(preview.run(read(json, WorkspaceImportFile.class)));

        assertThat(result.get(Kind.INVOICES).added()).isEqualTo(2);
        assertThat(result.get(Kind.QUOTES).added()).isEqualTo(2);
        assertThat(result.get(Kind.ACTIVITY_REPORTS).added()).isEqualTo(2);
        assertThat(result.get(Kind.PURCHASE_ORDERS).added()).isEqualTo(2);
        assertThat(result.get(Kind.CONTACT_INTERACTIONS).added()).isEqualTo(2);
        assertThat(result.get(Kind.CONTACT_RELATIONS).added()).isEqualTo(2);
        assertThat(result.get(Kind.CONTACT_RELATIONS).duplicates()).isEqualTo(1);
        assertThat(result.get(Kind.CONTACT_RELATIONS).invalid()).isEqualTo(1);
    }

    @Test
    void restoresBackupWithTwentyActiveAndArchivedCvProfilesPreservingOrder() throws Exception {
        StringBuilder cvs = new StringBuilder("[");
        for (int i = 0; i < CvProfileService.PROFILES_MAX; i++) {
            cvs.append("{\"name\":\"Active ").append(i).append("\",\"archived\":false},");
        }
        cvs.append("{\"name\":\"Archived Old\",\"archived\":true}]");
        WorkspaceImportFile file = read("{\"cvProfiles\":" + cvs + "}", WorkspaceImportFile.class);

        // Dry run accepts all 21 (20 active + 1 archived)
        var dryRun = new WorkspaceExtendedImportRun(1L, writers, validator, false, Map.of(), Map.of(), Map.of());
        Map<Kind, WorkspaceImportReport.Section> dry = byKind(dryRun.run(file));
        assertThat(dry.get(Kind.CV_PROFILES).added()).isEqualTo(21);
        assertThat(dry.get(Kind.CV_PROFILES).invalid()).isZero();

        // Apply run creates archived first (while activeCount < 20), then 20 actives, and reorders in original order
        java.util.concurrent.atomic.AtomicLong seq = new java.util.concurrent.atomic.AtomicLong(100);
        when(cvProfiles.create(eq(99L), eq(1L), any())).thenAnswer(inv -> {
            CvProfileDtos.Details d = inv.getArgument(2);
            long id = seq.incrementAndGet();
            return read("{\"id\":" + id + ",\"name\":\"" + d.name() + "\"}", CvProfileDtos.Profile.class);
        });
        var applyRun = new WorkspaceExtendedImportRun(1L, writers, validator, true, Map.of(), Map.of(), Map.of());
        Map<Kind, WorkspaceImportReport.Section> applied = byKind(applyRun.run(file));
        assertThat(applied.get(Kind.CV_PROFILES).added()).isEqualTo(21);
        assertThat(applied.get(Kind.CV_PROFILES).invalid()).isZero();
        // Archived CV got id 101 (created first so 20-active cap wasn't hit), and reorder places it LAST (original index 20)
        verify(cvProfiles).archive(1L, 101L, true);
        org.mockito.ArgumentCaptor<List<Long>> orderCap = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(cvProfiles).reorder(eq(1L), orderCap.capture());
        assertThat(orderCap.getValue()).hasSize(21);
        assertThat(orderCap.getValue().getLast()).isEqualTo(101L);
    }

    @Test
    void acceptsBlankIbanRejectsMalformedIbanAndHandlesMissingUserIdOnCvImport() throws Exception {
        // Blank IBAN in GDPR export JSON must NOT be rejected as "Invalid IBAN"
        WorkspaceImportFile blankIban = read("""
            {"billing": {"legalName": "Beta SASU", "iban": "   ", "bic": "   ", "siret": "12345678901234"}}
            """, WorkspaceImportFile.class);
        var okRun = new WorkspaceExtendedImportRun(1L, writers, validator, true, Map.of(), Map.of(), Map.of());
        Map<Kind, WorkspaceImportReport.Section> okSections = byKind(okRun.run(blankIban));
        assertThat(okSections.get(Kind.BILLING).added()).isEqualTo(1);
        assertThat(okSections.get(Kind.BILLING).invalid()).isZero();
        verify(billing).importIdentity(eq(1L), any());

        // Malformed non-blank IBAN is still rejected
        WorkspaceImportFile badIban = read("""
            {"billing": {"legalName": "Bad SASU", "iban": "NOT-AN-IBAN"}}
            """, WorkspaceImportFile.class);
        Map<Kind, WorkspaceImportReport.Section> badSections = byKind(
            new WorkspaceExtendedImportRun(1L, writers, validator, false, Map.of(), Map.of(), Map.of()).run(badIban));
        assertThat(badSections.get(Kind.BILLING).invalid()).isEqualTo(1);

        // Missing userId marks CV profile invalid cleanly
        when(writers.userIdFor(1L)).thenReturn(null);
        WorkspaceImportFile cvFile = read("""
            {"cvProfiles": [{"name": "Orphan CV", "archived": false}]}
            """, WorkspaceImportFile.class);
        Map<Kind, WorkspaceImportReport.Section> noUser = byKind(
            new WorkspaceExtendedImportRun(1L, writers, validator, false, Map.of(), Map.of(), Map.of()).run(cvFile));
        assertThat(noUser.get(Kind.CV_PROFILES).invalid()).isEqualTo(1);
    }

    @Test
    void coversStructuralDuplicatesNullParentIdsConstraintViolationsAndRemapEdges() throws Exception {
        // Existing billing with siret only (legalName blank) triggers duplicate; existing invoices/quotes without number trigger struct dup
        when(billing.get(1L)).thenReturn(read("{\"siret\":\"55210055400012\"}", BillingIdentityDto.class));
        when(invoices.list(1L)).thenReturn(List.of(read(
            "{\"clientId\":100,\"periodStart\":\"2026-01-01\",\"periodEnd\":\"2026-01-31\"," +
                "\"lines\":[{\"description\":\"Dev\",\"quantity\":1,\"unitPrice\":500}]}", InvoiceDtos.Invoice.class)));
        when(quotes.list(1L)).thenReturn(List.of(read(
            "{\"clientId\":100,\"validityDays\":30,\"lines\":[{\"description\":\"Audit\",\"quantity\":1,\"unitPrice\":700}]}",
            QuoteDtos.Quote.class)));
        when(testimonials.list(1L)).thenReturn(List.of(
            read("{\"authorName\":null,\"text\":null}", TestimonialDtos.Testimonial.class),
            read("{\"authorName\":\"Alice\",\"text\":\"Already present testimonial text here.\"}", TestimonialDtos.Testimonial.class)));

        String json = """
            {
              "billing": {"legalName": "  ", "siret": "12345678901234"},
              "invoices": [
                {"kind": "INVOICE", "clientId": null, "lines": [{"description": "NoClient", "quantity": 1, "unitPrice": 100, "vatRate": 20}]},
                {"kind": "INVOICE", "clientId": 10, "periodStart": "2026-01-01", "periodEnd": "2026-01-31",
                  "lines": [{"description": "Dev", "quantity": 1, "unitPrice": 500, "vatRate": 20}]}
              ],
              "quotes": [
                {"clientId": null, "validityDays": 30, "lines": [{"description": "NoClient", "quantity": 1, "unitPrice": 100, "vatRate": 20}]},
                {"clientId": 10, "validityDays": 30, "lines": [{"description": "Audit", "quantity": 1, "unitPrice": 700, "vatRate": 20}]}
              ],
              "activityReports": [
                {"projectId": null, "year": 2026, "month": 1},
                {"projectId": 20, "year": 2150, "month": 1},
                {"projectId": 20, "year": 2026, "month": 0}
              ],
              "purchaseOrders": [
                {"projectId": null, "number": "PO-NULL"},
                {"projectId": 20, "number": "PO-NO-AMEND"}
              ],
              "contactInteractions": [
                {"contactId": null, "occurredOn": "2026-01-10", "channel": "EMAIL", "direction": "INCOMING"}
              ],
              "contactRelations": [
                {"contactId": null, "otherId": 31},
                {"contactId": 30, "otherId": null},
                {"contactId": 30, "otherId": 32, "otherName": "SameTarget"}
              ],
              "experiences": [
                {"employer": "SoloCo", "title": "Architect", "startsOn": "2023-01-01"}
              ],
              "cvProfiles": [
                {"name": "Single CV", "archived": false, "isDefault": false, "language": "FR",
                  "missions": [null, {"id": null, "text": "x"}], "positions": null}
              ],
              "testimonials": [
                {"authorName": "   ", "text": "Valid body long enough to pass", "status": "APPROVED"},
                {"authorName": "Someone", "text": "   ", "status": "APPROVED"}
              ],
              "pipelineTemplates": [
                {"name": "NoSteps", "steps": null}
              ]
            }
            """;

        when(purchaseOrders.create(eq(1L), eq(200L), any()))
            .thenReturn(read("{\"id\":501,\"projectId\":200,\"number\":\"PO-NO-AMEND\"}", PurchaseOrderDtos.Order.class));
        when(career.createExperience(eq(1L), any()))
            .thenReturn(read("{\"id\":401,\"employer\":\"SoloCo\",\"title\":\"Architect\"}", CareerDtos.Experience.class));
        when(cvProfiles.create(eq(99L), eq(1L), any()))
            .thenReturn(read("{\"id\":610,\"name\":\"Single CV\"}", CvProfileDtos.Profile.class));

        // Map contact 30 & 32 to SAME target ID 300 to hit (c1 != PENDING && c1.equals(c2))
        var run = new WorkspaceExtendedImportRun(1L, writers, validator, true,
            Map.of(10L, 100L), Map.of(30L, 300L, 31L, 301L, 32L, 300L), Map.of(20L, 200L));
        Map<Kind, WorkspaceImportReport.Section> res = byKind(run.run(read(json, WorkspaceImportFile.class)));

        assertThat(res.get(Kind.BILLING).duplicates()).isEqualTo(1);
        assertThat(res.get(Kind.INVOICES).duplicates()).isEqualTo(1);
        assertThat(res.get(Kind.INVOICES).invalid()).isEqualTo(1);
        assertThat(res.get(Kind.QUOTES).duplicates()).isEqualTo(1);
        assertThat(res.get(Kind.QUOTES).invalid()).isEqualTo(1);
        assertThat(res.get(Kind.ACTIVITY_REPORTS).invalid()).isEqualTo(3);
        assertThat(res.get(Kind.PURCHASE_ORDERS).added()).isEqualTo(1);
        assertThat(res.get(Kind.PURCHASE_ORDERS).invalid()).isEqualTo(1);
        assertThat(res.get(Kind.CONTACT_INTERACTIONS).invalid()).isEqualTo(1);
        assertThat(res.get(Kind.CONTACT_RELATIONS).invalid()).isEqualTo(3);
        assertThat(res.get(Kind.EXPERIENCES).added()).isEqualTo(1);
        assertThat(res.get(Kind.CV_PROFILES).added()).isEqualTo(1);
        assertThat(res.get(Kind.TESTIMONIALS).added()).isZero();
        assertThat(res.get(Kind.PIPELINE_TEMPLATES).invalid()).isEqualTo(1);
        verify(cvProfiles, never()).makeDefault(anyLong(), anyLong());
        verify(cvProfiles, never()).reorder(anyLong(), any());
    }

    @Test
    void coversValidationErrorsNullExperienceIdsArchivedExistingCvAndTestimonialTextNull() throws Exception {
        // Existing archived CV profile + 20 active CVs (activeCount == PROFILES_MAX while hasArchived == true)
        List<CvProfileDtos.Profile> existingCvs = new java.util.ArrayList<>();
        existingCvs.add(read("{\"id\":1,\"name\":\"Old Arch\",\"archived\":true}", CvProfileDtos.Profile.class));
        for (int i = 0; i < CvProfileService.PROFILES_MAX; i++) {
            existingCvs.add(read("{\"id\":" + (i + 2) + ",\"name\":\"Act " + i + "\",\"archived\":false}", CvProfileDtos.Profile.class));
        }
        when(cvProfiles.list(1L)).thenReturn(existingCvs);
        when(career.experiences(1L)).thenReturn(List.of(read(
            "{\"id\":888,\"employer\":\"DupCo\",\"title\":\"Dev\",\"startsOn\":\"2020-01-01\"}", CareerDtos.Experience.class)));
        when(testimonials.list(1L)).thenReturn(List.of(
            read("{\"authorName\":\"NoTextAuthor\",\"text\":null}", TestimonialDtos.Testimonial.class)));

        String longStr = "x".repeat(1200);
        String json = """
            {
              "billing": {"legalName": "%s"},
              "activityReports": [
                {"projectId": 20, "year": 2026, "month": 13},
                {"projectId": 20, "year": 2026, "month": 2, "comment": "%s"}
              ],
              "contactRelations": [
                {"contactId": 30, "otherId": 31, "otherName": "LongNote", "note": "%s"}
              ],
              "experiences": [
                {"employer": "DupCo", "title": "Dev", "startsOn": "2020-01-01"},
                {"id": 55, "employer": "NullCreatedIdCo", "title": "Lead", "startsOn": "2024-01-01"}
              ],
              "cvProfiles": [
                {"name": "Incoming Archived", "archived": true},
                {"name": "Incoming Active Over Cap", "archived": false}
              ]
            }
            """.formatted(longStr, longStr, longStr);

        when(career.createExperience(eq(1L), any()))
            .thenReturn(read("{\"id\":null,\"employer\":\"NullCreatedIdCo\",\"title\":\"Lead\"}", CareerDtos.Experience.class));
        when(cvProfiles.createArchived(eq(99L), eq(1L), any()))
            .thenReturn(read("{\"id\":501,\"name\":\"Incoming Archived\",\"archived\":true}", CvProfileDtos.Profile.class));

        var run = new WorkspaceExtendedImportRun(1L, writers, validator, true,
            Map.of(10L, 100L), Map.of(30L, 300L, 31L, 301L), Map.of(20L, 200L));
        Map<Kind, WorkspaceImportReport.Section> res = byKind(run.run(read(json, WorkspaceImportFile.class)));

        assertThat(res.get(Kind.BILLING).invalid()).isEqualTo(1);
        assertThat(res.get(Kind.ACTIVITY_REPORTS).invalid()).isEqualTo(2);
        assertThat(res.get(Kind.CONTACT_RELATIONS).invalid()).isEqualTo(1);
        assertThat(res.get(Kind.EXPERIENCES).duplicates()).isEqualTo(1);
        assertThat(res.get(Kind.EXPERIENCES).added()).isEqualTo(1);
        assertThat(res.get(Kind.CV_PROFILES).added()).isEqualTo(1);
        assertThat(res.get(Kind.CV_PROFILES).invalid()).isEqualTo(1);
    }
}
