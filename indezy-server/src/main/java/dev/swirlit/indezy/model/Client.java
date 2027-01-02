package dev.swirlit.indezy.model;

import dev.swirlit.indezy.model.enums.ActivityReportLayout;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.BatchSize;

import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "clients", indexes = {
    @Index(name = "idx_clients_freelance", columnList = "freelance_id"),
    @Index(name = "idx_clients_freelance_siren", columnList = "freelance_id, siren"),
    @Index(name = "idx_clients_freelance_final", columnList = "freelance_id, is_final"),
    @Index(name = "idx_clients_freelance_company_name", columnList = "freelance_id, company_name")
})
@Getter
@Setter
public class Client extends BaseEntity {

    @NotBlank
    @Column(name = "company_name", nullable = false)
    private String companyName;

    @Column(name = "address")
    private String address;

    @NotBlank
    @Column(name = "city", nullable = false)
    private String city;

    @Column(name = "domain")
    private String domain;

    @NotNull
    @Column(name = "is_final", nullable = false)
    private Boolean isFinal;

    @Column(name = "notes", columnDefinition = "TEXT")
    private String notes;

    /** Quality rating from 1 (poor) to 5 (excellent); null when not yet rated. */
    @Column(name = "rating")
    private Integer rating;

    /** Flags clients to avoid (payment delays, ghosting, bad process). */
    @Column(name = "is_blacklisted", nullable = false, columnDefinition = "boolean default false")
    private Boolean isBlacklisted = false;

    /** Explanation shown when the client is blacklisted. */
    @Column(name = "blacklist_reason", columnDefinition = "TEXT")
    private String blacklistReason;

    /** The client's SIREN, stated on its invoices. */
    @Column(name = "siren", length = 9)
    private String siren;

    /** Optional 14-digit SIRET; its first 9 digits derive {@link #siren} when SIREN is blank. */
    @Column(name = "siret", length = 14)
    private String siret;

    /** The client's intra-community VAT number, stated on its invoices. */
    @Column(name = "vat_number", length = 20)
    private String vatNumber;

    /*
     * Template of the activity report PDFs of missions through this client (the ESN when the mission has one,
     * otherwise the final client). Null fields use the defaults: standard title, daily table, location column, French.
     */
    @Column(name = "activity_report_title", length = 120)
    private String activityReportTitle;

    @Enumerated(EnumType.STRING)
    @Column(name = "activity_report_layout")
    private ActivityReportLayout activityReportLayout;

    @Column(name = "activity_report_shows_location")
    private Boolean activityReportShowsLocation;

    @Enumerated(EnumType.STRING)
    @Column(name = "activity_report_language")
    private DocumentLanguage activityReportLanguage;

    /** Free text printed at the bottom of the PDF, such as where to send the signed report. */
    @Column(name = "activity_report_footer", length = 500)
    private String activityReportFooter;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "freelance_id", nullable = false)
    private Freelance freelance;

    @OneToMany(mappedBy = "client", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    @BatchSize(size = 50)
    private List<Project> projects = new ArrayList<>();

    @OneToMany(mappedBy = "middleman", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    @BatchSize(size = 50)
    private List<Project> middlemanProjects = new ArrayList<>();

    @OneToMany(mappedBy = "client", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    @BatchSize(size = 50)
    private List<Contact> contacts = new ArrayList<>();

    /** Coerce null to false so the non-nullable column is always populated. */
    public void setIsBlacklisted(final Boolean isBlacklisted) {
        this.isBlacklisted = isBlacklisted != null && isBlacklisted;
    }

    // Custom getters and setters for collections to prevent EI_EXPOSE_REP
    public List<Project> getProjects() {
        return projects != null ? new ArrayList<>(projects) : new ArrayList<>();
    }

    public void setProjects(final List<Project> projects) {
        this.projects = projects != null ? new ArrayList<>(projects) : new ArrayList<>();
    }

    public List<Project> getMiddlemanProjects() {
        return middlemanProjects != null ? new ArrayList<>(middlemanProjects) : new ArrayList<>();
    }

    public void setMiddlemanProjects(final List<Project> middlemanProjects) {
        this.middlemanProjects = middlemanProjects != null ? new ArrayList<>(middlemanProjects) : new ArrayList<>();
    }

    public List<Contact> getContacts() {
        return contacts != null ? new ArrayList<>(contacts) : new ArrayList<>();
    }

    public void setContacts(final List<Contact> contacts) {
        this.contacts = contacts != null ? new ArrayList<>(contacts) : new ArrayList<>();
    }
}
