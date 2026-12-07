package com.forgeflow.factorytime;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class FactoryTime {
    private final ZoneId zone;

    public FactoryTime(@Value("${forgeflow.factory.zone:Asia/Kolkata}") String zone) {
        this.zone = ZoneId.of(zone);
    }

    public Timestamp now() {
        return Timestamp.valueOf(LocalDateTime.now(zone).withNano(0));
    }

    public String zone() { return zone.getId(); }
}
