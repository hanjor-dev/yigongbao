package com.yigongbao.module.design.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record ProcessingApplicationDocumentDTO(@NotNull @Min(0) Integer expectedRevision) {}
