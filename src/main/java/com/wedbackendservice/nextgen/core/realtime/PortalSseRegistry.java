package com.wedbackendservice.nextgen.core.realtime;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Slf4j
@Service
public class PortalSseRegistry {

  private static final long SSE_TIMEOUT_MS = 30 * 60 * 1000L;
  private static final int MAX_EMITTERS = 200;

  private final List<SseEmitter> emitters = new CopyOnWriteArrayList<>();

  public SseEmitter subscribe() {
    while (emitters.size() >= MAX_EMITTERS) {
      SseEmitter oldest = emitters.remove(0);
      try {
        oldest.complete();
      } catch (Exception ignored) {
      }
    }

    SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
    emitter.onCompletion(() -> emitters.remove(emitter));
    emitter.onTimeout(
        () -> {
          emitters.remove(emitter);
          try {
            emitter.complete();
          } catch (Exception ignored) {
          }
        });
    emitter.onError(ex -> emitters.remove(emitter));

    emitters.add(emitter);
    try {
      emitter.send(
          SseEmitter.event()
              .name("connected")
              .data(Map.of("status", "CONNECTED", "timestamp", Instant.now().toString())));
    } catch (IOException ex) {
      emitters.remove(emitter);
    }
    return emitter;
  }

  public void broadcast(PortalEventMessage event) {
    if (event == null || emitters.isEmpty()) {
      return;
    }
    for (SseEmitter emitter : emitters) {
      try {
        emitter.send(
            SseEmitter.event()
                .id(event.getEventId())
                .name("portal-update")
                .data(event));
      } catch (Exception ex) {
        emitters.remove(emitter);
        log.debug("[SSE] Client disconnected during broadcast: {}", ex.getMessage());
      }
    }
  }

  @Scheduled(fixedDelay = 25000)
  public void sendHeartbeat() {
    if (emitters.isEmpty()) {
      return;
    }
    for (SseEmitter emitter : emitters) {
      try {
        emitter.send(SseEmitter.event().comment("heartbeat"));
      } catch (Exception ex) {
        emitters.remove(emitter);
        log.debug("[SSE] Client disconnected during heartbeat: {}", ex.getMessage());
      }
    }
  }

  public int getActiveConnections() {
    return emitters.size();
  }
}
