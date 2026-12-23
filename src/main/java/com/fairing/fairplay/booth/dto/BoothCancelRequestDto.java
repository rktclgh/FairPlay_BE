package com.fairing.fairplay.booth.dto;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class BoothCancelRequestDto {
    private String cancelReason;
    private String token; // 승인 이메일의 취소 링크에 담긴 서명 토큰
}