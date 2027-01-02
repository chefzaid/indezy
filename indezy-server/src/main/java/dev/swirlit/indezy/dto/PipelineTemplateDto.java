package dev.swirlit.indezy.dto;

import java.util.List;

/** A saved recruitment process: its steps in order, and the client or ESN it is usual for (or none). */
public record PipelineTemplateDto(Long id, String name, Long clientId, String clientName, List<Step> steps, Long version) {

    public PipelineTemplateDto {
        steps = steps == null ? List.of() : List.copyOf(steps);
    }

    public PipelineTemplateDto(Long id, String name, Long clientId, String clientName, List<Step> steps) {
        this(id, name, clientId, clientName, steps, null);
    }

    @Override
    public String toString() {
        return "PipelineTemplateDto[id=" + id + ", clientId=" + clientId + ", steps=" + steps.size() + "]";
    }

    /** One step of the process, with the preparation items it starts with. */
    public record Step(String title, List<String> checklist) {

        public Step {
            checklist = checklist == null ? List.of() : List.copyOf(checklist);
        }
    }
}
