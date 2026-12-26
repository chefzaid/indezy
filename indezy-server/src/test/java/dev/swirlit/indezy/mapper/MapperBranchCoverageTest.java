package dev.swirlit.indezy.mapper;

import dev.swirlit.indezy.dto.InterviewStepDto;
import dev.swirlit.indezy.dto.ProjectDto;
import dev.swirlit.indezy.dto.StepChecklistItemDto;
import dev.swirlit.indezy.dto.UserDto;
import dev.swirlit.indezy.dto.UserNotificationSettingsDto;
import dev.swirlit.indezy.dto.UserPreferencesDto;
import dev.swirlit.indezy.model.ContractCheck;
import dev.swirlit.indezy.model.InterviewStep;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.SkillDetail;
import dev.swirlit.indezy.model.StepChecklistItem;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.ContractPoint;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.SkillLevel;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Branch coverage checks for generated MapStruct mappers and Project entity defensive guards. */
class MapperBranchCoverageTest {

    @Test
    void coversInterviewStepMapperNullAndChecklistBranches() {
        InterviewStepMapperImpl mapper = new InterviewStepMapperImpl();
        assertThat(mapper.toDto(null)).isNull();
        assertThat(mapper.toEntity(null)).isNull();
        mapper.updateEntity(null, new InterviewStep());

        // Project == null, null checklist list, and null item in list
        InterviewStep bare = new InterviewStep();
        bare.setTitle("Screen");
        bare.setChecklist(null);
        InterviewStepDto dto = mapper.toDto(bare);
        assertThat(dto.getProjectId()).isNull();
        assertThat(dto.getProjectRole()).isNull();
        assertThat(dto.getChecklist()).isEmpty();
        assertThat(mapper.stepChecklistItemToStepChecklistItemDto(null)).isNull();
        assertThat(mapper.stepChecklistItemListToStepChecklistItemDtoList(null)).isNull();
        assertThat(mapper.stepChecklistItemDtoToStepChecklistItem(null)).isNull();
        assertThat(mapper.stepChecklistItemDtoListToStepChecklistItemList(null)).isNull();

        // updateEntity with non-null target checklist + non-null source, then null source, then null target + non-null/null source
        InterviewStep target = new InterviewStep();
        target.setChecklist(new ArrayList<>(List.of(new StepChecklistItem("Old", false))));
        InterviewStepDto patchWithList = new InterviewStepDto();
        patchWithList.setTitle("Tech");
        patchWithList.setChecklist(List.of(new StepChecklistItemDto("New", true)));
        mapper.updateEntity(patchWithList, target);
        assertThat(target.getChecklist()).hasSize(1);

        InterviewStepDto patchNullList = new InterviewStepDto();
        patchNullList.setChecklist(null);
        mapper.updateEntity(patchNullList, target);
        assertThat(target.getChecklist()).isEmpty();

        ReflectionTestUtils.setField(target, "checklist", null);
        mapper.updateEntity(patchWithList, target);
        assertThat(target.getChecklist()).hasSize(1);

        ReflectionTestUtils.setField(target, "checklist", null);
        mapper.updateEntity(patchNullList, target);
        assertThat(target.getChecklist()).isEmpty();
    }

    @Test
    void coversUserMapperNullGuardAndUpdateBranches() {
        UserMapperImpl mapper = new UserMapperImpl();
        assertThat(mapper.toDto(null)).isNull();
        mapper.updateEntity(null, new User());
        assertThat(mapper.toNotificationSettingsDto(null)).isNull();
        mapper.updateNotificationSettings(null, new User());
        assertThat(mapper.toPreferencesDto(null)).isNull();
        mapper.updatePreferences(null, new User());
        assertThat(mapper.toSecuritySettingsDto(null)).isNull();
        assertThat(mapper.skillDetailToSkillDetailDto(null)).isNull();
        assertThat(mapper.stringSkillDetailMapToStringSkillDetailDtoMap(null)).isNull();

        User user = new User() {
            @Override
            public List<String> getSkills() {
                return null;
            }

            @Override
            public List<String> getLanguages() {
                return null;
            }

            @Override
            public java.util.Set<dev.swirlit.indezy.model.enums.DigestSection> getWeeklyDigestSections() {
                return null;
            }
        };
        user.setFirstName("Alice");
        user.setLastName("Dupont");
        Map<String, SkillDetail> skillMap = new HashMap<>();
        skillMap.put("java", new SkillDetail(SkillLevel.EXPERT, 10));
        skillMap.put("nullVal", null);
        UserDto dto = mapper.toDto(user);
        assertThat(dto.getSkills()).isNull();
        assertThat(mapper.stringSkillDetailMapToStringSkillDetailDtoMap(skillMap)).containsKey("java");

        // updateNotificationSettings and updatePreferences with all-null fields (no-op branches)
        mapper.updateNotificationSettings(new UserNotificationSettingsDto(), user);
        mapper.updatePreferences(new UserPreferencesDto(), user);
        assertThat(mapper.toSecuritySettingsDto(user)).isNotNull();
    }

    @Test
    void coversProjectMapperAndProjectEntityDefensiveBranches() {
        ProjectMapperImpl mapper = new ProjectMapperImpl();
        ReflectionTestUtils.setField(mapper, "interviewStepMapper", new InterviewStepMapperImpl());

        assertThat(mapper.toDto(null)).isNull();
        assertThat(mapper.toEntity(null)).isNull();
        mapper.updateEntity(null, new Project());
        assertThat(mapper.interviewStepListToInterviewStepDtoList(null)).isNull();
        assertThat(mapper.contractCheckToContractCheckDto(null)).isNull();
        assertThat(mapper.contractCheckListToContractCheckDtoList(null)).isNull();

        Project bare = new Project();
        bare.setRole("Lead");
        bare.setDocuments(null);
        bare.setContractChecks(null);
        bare.setSteps(null);
        ProjectDto bareDto = mapper.toDto(bare);
        assertThat(bareDto.getFreelanceId()).isNull();
        assertThat(bareDto.getClientId()).isNull();
        assertThat(bareDto.getClientName()).isNull();
        assertThat(bareDto.getDocuments()).isEmpty();

        ProjectDto withDocs = new ProjectDto();
        withDocs.setRole("Arch");
        withDocs.setDocuments(null);
        assertThat(mapper.toEntity(withDocs).getDocuments()).isEmpty();

        // Project entity null-collection getters, FORFAIT without fixedBudget, and 0 clientDailyRate marginPercentage
        ReflectionTestUtils.setField(bare, "documents", null);
        ReflectionTestUtils.setField(bare, "contractChecks", null);
        ReflectionTestUtils.setField(bare, "steps", null);
        assertThat(bare.getDocuments()).isEmpty();
        assertThat(bare.getContractChecks()).isEmpty();
        assertThat(bare.getSteps()).isEmpty();

        bare.setPricingKind(OfferPricingKind.FORFAIT);
        bare.setFixedBudget(null);
        bare.setDailyRate(600);
        bare.setDaysPerYear(200);
        bare.setDurationInMonths(6);
        assertThat(bare.getTotalRevenue()).isEqualTo(60000);
        assertThat(bare.missionValue()).isEqualTo(60000.0);

        bare.setClientDailyRate(0);
        assertThat(bare.getMargin()).isEqualTo(-600);
        assertThat(bare.getMarginPercentage()).isNull();

        ContractCheck check = new ContractCheck(ContractPoint.PAYMENT_TERMS, true, "30j");
        assertThat(mapper.contractCheckToContractCheckDto(check).note()).isEqualTo("30j");
    }

    @Test
    void coversContactMapperNullAndRelationBranches() {
        ContactMapperImpl mapper = new ContactMapperImpl();
        assertThat(mapper.toDto(null)).isNull();
        assertThat(mapper.toEntity(null)).isNull();
        mapper.updateEntity(null, new dev.swirlit.indezy.model.Contact());

        // Contact without client, freelance, manager, or lastName
        dev.swirlit.indezy.model.Contact minimal = new dev.swirlit.indezy.model.Contact();
        minimal.setFirstName("Solo");
        dev.swirlit.indezy.dto.ContactDto minDto = mapper.toDto(minimal);
        assertThat(minDto.getClientId()).isNull();
        assertThat(minDto.getClientName()).isNull();
        assertThat(minDto.getFreelanceId()).isNull();
        assertThat(minDto.getManagerId()).isNull();
        assertThat(minDto.getManagerName()).isNull();
        assertThat(minDto.getFullName()).isEqualTo("Solo");

        // Contact with client, freelance, manager, and lastName + toEntity & updateEntity
        dev.swirlit.indezy.model.Client client = new dev.swirlit.indezy.model.Client();
        client.setId(2L);
        client.setCompanyName("Acme");
        dev.swirlit.indezy.model.Freelance freelance = new dev.swirlit.indezy.model.Freelance();
        freelance.setId(3L);
        dev.swirlit.indezy.model.Contact manager = new dev.swirlit.indezy.model.Contact();
        manager.setId(4L);
        manager.setFirstName("Boss");
        manager.setLastName("Lead");
        dev.swirlit.indezy.model.Contact full = new dev.swirlit.indezy.model.Contact();
        full.setFirstName("Jane");
        full.setLastName("Doe");
        full.setClient(client);
        full.setFreelance(freelance);
        full.setManager(manager);

        dev.swirlit.indezy.dto.ContactDto fullDto = mapper.toDto(full);
        assertThat(fullDto.getClientId()).isEqualTo(2L);
        assertThat(fullDto.getClientName()).isEqualTo("Acme");
        assertThat(fullDto.getFreelanceId()).isEqualTo(3L);
        assertThat(fullDto.getManagerId()).isEqualTo(4L);
        assertThat(fullDto.getManagerName()).isEqualTo("Boss Lead");
        assertThat(fullDto.getFullName()).isEqualTo("Jane Doe");

        dev.swirlit.indezy.model.Contact entity = mapper.toEntity(fullDto);
        assertThat(entity.getFirstName()).isEqualTo("Jane");
        mapper.updateEntity(fullDto, minimal);
        assertThat(minimal.getLastName()).isEqualTo("Doe");
    }

    @Test
    void coversClientSeasonAndSourceMapperNullAndFilteringBranches() {
        ClientMapperImpl clientMapper = new ClientMapperImpl();
        assertThat(clientMapper.toDto(null)).isNull();
        assertThat(clientMapper.toEntity(null)).isNull();
        clientMapper.updateEntity(null, new dev.swirlit.indezy.model.Client());
        dev.swirlit.indezy.model.Client bareClient = new dev.swirlit.indezy.model.Client();
        bareClient.setCompanyName("Acme");
        assertThat(clientMapper.toDto(bareClient).getFreelanceId()).isNull();

        SeasonMapperImpl seasonMapper = new SeasonMapperImpl();
        assertThat(seasonMapper.toDto(null)).isNull();
        assertThat(seasonMapper.toEntity(null)).isNull();
        seasonMapper.updateEntity(null, new dev.swirlit.indezy.model.Season());
        dev.swirlit.indezy.model.Season bareSeason = new dev.swirlit.indezy.model.Season();
        bareSeason.setName("S1");
        assertThat(seasonMapper.toDto(bareSeason).getFreelanceId()).isNull();

        SourceMapperImpl sourceMapper = new SourceMapperImpl();
        assertThat(sourceMapper.toDto(null)).isNull();
        assertThat(sourceMapper.toEntity(null)).isNull();
        sourceMapper.updateEntity(null, new dev.swirlit.indezy.model.Source());

        dev.swirlit.indezy.model.Source source = new dev.swirlit.indezy.model.Source();
        source.setName("Malt");
        Project archived = new Project();
        archived.setArchivedAt(java.time.LocalDateTime.now());
        archived.setDailyRate(500);
        Project forfait = new Project();
        forfait.setPricingKind(OfferPricingKind.FORFAIT);
        forfait.setDailyRate(600);
        Project nullRate = new Project();
        nullRate.setDailyRate(null);
        Project zeroRate = new Project();
        zeroRate.setDailyRate(0);
        Project valid = new Project();
        valid.setDailyRate(700);
        source.setProjects(List.of(archived, forfait, nullRate, zeroRate, valid));

        dev.swirlit.indezy.dto.SourceDto sourceDto = sourceMapper.toDto(source);
        assertThat(sourceDto.getFreelanceId()).isNull();
        assertThat(sourceDto.getTotalProjects()).isEqualTo(4);
        assertThat(sourceDto.getAverageDailyRate()).isEqualTo(700.0);
    }
}
