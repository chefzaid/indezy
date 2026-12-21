package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.enums.WorkMode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NetworkPipelineServiceTest {

    @Test
    void derivesWorkModeFromWeeklyAndMonthlyRemoteDays() {
        assertThat(NetworkPipelineService.workModeFromWeekly(null)).isNull();
        assertThat(NetworkPipelineService.workModeFromWeekly(0)).isEqualTo(WorkMode.ONSITE);
        assertThat(NetworkPipelineService.workModeFromWeekly(2)).isEqualTo(WorkMode.HYBRID);
        assertThat(NetworkPipelineService.workModeFromWeekly(5)).isEqualTo(WorkMode.REMOTE);

        assertThat(NetworkPipelineService.workModeFromMonthly(null)).isNull();
        assertThat(NetworkPipelineService.workModeFromMonthly(0)).isEqualTo(WorkMode.ONSITE);
        assertThat(NetworkPipelineService.workModeFromMonthly(8)).isEqualTo(WorkMode.HYBRID);
        assertThat(NetworkPipelineService.workModeFromMonthly(20)).isEqualTo(WorkMode.REMOTE);
    }

    @Test
    void cleansCommaSeparatedTechStacks() {
        assertThat(NetworkPipelineService.cleanStack(null)).isNull();
        assertThat(NetworkPipelineService.cleanStack("   ")).isNull();
        assertThat(NetworkPipelineService.cleanStack("Java,  Spring Boot , , Kafka ")).isEqualTo("Java, Spring Boot, Kafka");
    }
}
