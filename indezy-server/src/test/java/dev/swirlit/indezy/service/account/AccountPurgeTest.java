package dev.swirlit.indezy.service.account;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;

import java.sql.ResultSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AccountPurgeTest {

    @Test
    @SuppressWarnings("unchecked")
    void coversMissingUserUserWithoutWorkspaceAndUserWithWorkspace() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AccountPurge purge = new AccountPurge(jdbc);

        // 1. User not found (rs.next() == false -> email == null -> returns 0)
        ResultSet emptyRs = mock(ResultSet.class);
        when(emptyRs.next()).thenReturn(false);
        when(jdbc.query(eq("SELECT email FROM users WHERE id = ?"), any(ResultSetExtractor.class), eq(1L)))
            .thenAnswer(inv -> ((ResultSetExtractor<String>) inv.getArgument(1)).extractData(emptyRs));
        assertThat(purge.purge(1L)).isZero();

        // 2. User found, no freelance workspace (freelance rs.next() == false -> skips workspace())
        ResultSet emailRs = mock(ResultSet.class);
        when(emailRs.next()).thenReturn(true);
        when(emailRs.getString(1)).thenReturn("solo@indezy.test");
        when(jdbc.query(eq("SELECT email FROM users WHERE id = ?"), any(ResultSetExtractor.class), eq(2L)))
            .thenAnswer(inv -> ((ResultSetExtractor<String>) inv.getArgument(1)).extractData(emailRs));
        when(jdbc.query(eq("SELECT id FROM freelances WHERE LOWER(email) = LOWER(?)"), any(ResultSetExtractor.class), eq("solo@indezy.test")))
            .thenAnswer(inv -> ((ResultSetExtractor<Long>) inv.getArgument(1)).extractData(emptyRs));
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        assertThat(purge.purge(2L)).isPositive();

        // 3. User found with freelance workspace (both rs.next() == true -> runs network + workspace + account)
        ResultSet emailRs2 = mock(ResultSet.class);
        when(emailRs2.next()).thenReturn(true);
        when(emailRs2.getString(1)).thenReturn("dev@indezy.test");
        ResultSet freelanceRs = mock(ResultSet.class);
        when(freelanceRs.next()).thenReturn(true);
        when(freelanceRs.getLong(1)).thenReturn(77L);
        when(jdbc.query(eq("SELECT email FROM users WHERE id = ?"), any(ResultSetExtractor.class), eq(3L)))
            .thenAnswer(inv -> ((ResultSetExtractor<String>) inv.getArgument(1)).extractData(emailRs2));
        when(jdbc.query(eq("SELECT id FROM freelances WHERE LOWER(email) = LOWER(?)"), any(ResultSetExtractor.class), eq("dev@indezy.test")))
            .thenAnswer(inv -> ((ResultSetExtractor<Long>) inv.getArgument(1)).extractData(freelanceRs));
        assertThat(purge.purge(3L)).isGreaterThan(10);
    }
}
