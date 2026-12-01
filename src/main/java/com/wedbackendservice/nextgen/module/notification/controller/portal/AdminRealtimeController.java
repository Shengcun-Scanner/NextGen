package com.wedbackendservice.nextgen.module.notification.controller.portal;

import com.wedbackendservice.nextgen.core.realtime.PortalSseRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping({"/api/v1/admin/events", "/admin/events"})
@RequiredArgsConstructor
public class AdminRealtimeController {

  private final PortalSseRegistry portalSseRegistry;

  /** Luồng SSE realtime cho Portal quản trị (STAFF / ADMIN) */
  @PreAuthorize("hasAnyRole('STAFF','ADMIN')")
  @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public SseEmitter streamPortalEvents() {
    return portalSseRegistry.subscribe();
  }
}
