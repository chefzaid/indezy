package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.Season;
import dev.swirlit.indezy.model.Source;
import dev.swirlit.indezy.repository.ClientRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.SeasonRepository;
import dev.swirlit.indezy.repository.SourceRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ImportWorkspaceIndexTest {

    @Mock
    private SourceRepository sources;
    @Mock
    private ClientRepository clients;
    @Mock
    private ContactRepository contacts;
    @Mock
    private SeasonRepository seasons;
    @Mock
    private ProjectRepository projects;

    @Test
    void indexesWorkspaceEntitiesWithAndWithoutClientsAndFoldsContactKeys() {
        ImportWorkspaceIndex index = new ImportWorkspaceIndex(sources, clients, contacts, seasons, projects);

        Source s = new Source();
        s.setId(1L);
        s.setName("Malt");
        when(sources.findByFreelanceId(5L)).thenReturn(List.of(s));

        Client c = new Client();
        c.setId(2L);
        c.setCompanyName("Acme");
        when(clients.findByFreelanceId(5L)).thenReturn(List.of(c));

        Contact withEmail = new Contact();
        withEmail.setId(3L);
        withEmail.setEmail(" Ada@Acme.FR ");
        withEmail.setClient(c);
        Contact noEmailNoClient = new Contact();
        noEmailNoClient.setId(4L);
        noEmailNoClient.setEmail("   ");
        noEmailNoClient.setFirstName("Jean");
        noEmailNoClient.setLastName("Dupont");
        when(contacts.findByFreelanceId(5L)).thenReturn(List.of(withEmail, noEmailNoClient));

        Season season = new Season();
        season.setId(6L);
        season.setName("2026");
        when(seasons.findByFreelanceIdOrderByStartDateDesc(5L)).thenReturn(List.of(season));

        Project withClient = new Project();
        withClient.setId(7L);
        withClient.setRole("Java");
        withClient.setClient(c);
        withClient.setStartDate(LocalDate.of(2026, 6, 1));
        Project noClient = new Project();
        noClient.setId(8L);
        noClient.setRole("Go");
        when(projects.findByFreelanceId(5L)).thenReturn(List.of(withClient, noClient));

        ImportWorkspaceIndex.Keys keys = index.of(5L);
        assertThat(keys.sources()).containsEntry("malt", 1L);
        assertThat(keys.clients()).containsEntry("acme", 2L);
        assertThat(keys.contacts()).containsEntry("email:ada@acme.fr", 3L)
            .containsEntry("name:jean dupont|", 4L);
        assertThat(keys.seasons()).containsEntry("2026", 6L);
        assertThat(keys.projects()).containsEntry("java|acme|2026-06-01", 7L)
            .containsEntry("go||null", 8L);
        assertThat(ImportWorkspaceIndex.contact(null, null, null, null)).isEqualTo("name:|");
    }
}
