package com.wedbackendservice.nextgen.core.realtime;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalEventMessage {
  private String eventId;
  private String domain;
  private String action;
  private String referenceCode;
  private String message;
  private String timestamp;
}
