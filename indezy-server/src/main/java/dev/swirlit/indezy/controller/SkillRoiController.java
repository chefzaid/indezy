package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.SkillRoiDtos.SkillRoiReport;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.SkillRoiService;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Skill ROI & Rate-Lift Advisor API. */
@RestController
@RequestMapping("/analytics")
@RequiredArgsConstructor
@Validated
@Tag(name = "Career Analytics", description = "Skill ROI and daily-rate lift intelligence from recent job offers")
public class SkillRoiController {

    private final SkillRoiService service;
    private final AccessGuard accessGuard;

    @GetMapping("/skill-roi")
    @Operation(summary = "Compute top high-leverage adjacent skills and median TJM lift for the user's stack")
    public SkillRoiReport skillRoi(@RequestParam(required = false) @Size(max = 20) String regionCode,
                                   @RequestParam(required = false) Boolean remoteOnly) {
        accessGuard.requireWorkspace(null);
        return service.analyze(SecurityUtils.getCurrentUserId(), regionCode, remoteOnly);
    }
}
