package com.fairing.fairplay.qr.service;

import com.fairing.fairplay.core.security.CustomUserDetails;
import com.fairing.fairplay.qr.dto.scan.AdminForceCheckRequestDto;
import com.fairing.fairplay.qr.dto.scan.CheckResponseDto;
import com.fairing.fairplay.qr.dto.scan.ManualCheckRequestDto;
import com.fairing.fairplay.qr.dto.scan.QrCheckRequestDto;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class EntryExitService {

  private final QrTicketEntryService qrTicketEntryService;
  private final QrTicketExitService qrTicketExitService;

  // QR 체크인
  @Transactional
  public CheckResponseDto checkInWithQr(QrCheckRequestDto dto, CustomUserDetails staff) {
    return qrTicketEntryService.checkInWithQr(dto, staff);
  }

  // 수동 코드 체크인
  @Transactional
  public CheckResponseDto checkInWithManual(ManualCheckRequestDto dto, CustomUserDetails staff) {
    return qrTicketEntryService.checkInWithManual(dto, staff);
  }

  // QR 체크아웃
  @Transactional
  public CheckResponseDto checkOutWithQr(QrCheckRequestDto dto, CustomUserDetails staff) {
    return qrTicketExitService.checkOutWithQr(dto, staff);
  }

  // 수동 코드 체크아웃
  @Transactional
  public CheckResponseDto checkOutWithManual(ManualCheckRequestDto dto, CustomUserDetails staff) {
    return qrTicketExitService.checkOutWithManual(dto, staff);
  }

  @Transactional
  public CheckResponseDto adminForceCheck(AdminForceCheckRequestDto dto) {
    return qrTicketEntryService.adminForceCheck(dto);
  }
}
