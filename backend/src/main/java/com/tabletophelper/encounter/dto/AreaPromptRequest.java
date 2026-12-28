package com.tabletophelper.encounter.dto;

import lombok.Data;

import java.util.List;
import java.util.UUID;

/**
 * The DM's answer to a Battle Map prompt (D246 phase 5). Apply names the creatures to apply it to, a subset of those the
 * prompt names, or all of them when left out; Dismiss names the prompt, or every prompt when left out.
 */
@Data
public class AreaPromptRequest {

    private UUID promptId;

    private List<UUID> targetIds;
}
