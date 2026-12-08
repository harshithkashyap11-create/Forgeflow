package com.forgeflow.factory;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;
import static com.forgeflow.factory.FactoryStore.*;

@Service
class ScheduleReviews {
    private final FactoryStore store;
    private final ObjectMapper json;

    ScheduleReviews(FactoryStore store,ObjectMapper json) {
        this.store=store;
        this.json=json;
    }

    void save(String id,String kind,String owner,long version,Object draft) {
        String payload=json.writeValueAsString(draft);
        store.jdbc.update(connection->{
            var statement=connection.prepareStatement("""
                INSERT INTO factory_schedule_reviews (id,kind,owner,planning_version,recorded_at,payload) VALUES (?,?,?,?,?,?)
                """);
            statement.setString(1,id);
            statement.setString(2,kind);
            statement.setString(3,owner);
            statement.setLong(4,version);
            statement.setTimestamp(5,store.now());
            statement.setCharacterStream(6,new java.io.StringReader(payload),payload.length());
            return statement;
        });
    }

    List<Map<String,Object>> list(String user,String kind) {
        var actor=store.access.actor(user);
        actor.require(actor.cutting());
        return store.jdbc.queryForList("""
            SELECT id,planning_version,recorded_at,published_at FROM factory_schedule_reviews
            WHERE owner=? AND kind=? ORDER BY recorded_at DESC,id FETCH FIRST 30 ROWS ONLY
            """,user,kind);
    }

    <T> T read(String user,String id,String kind,Class<T> type,boolean openOnly) {
        var actor=store.access.actor(user);
        actor.require(actor.cutting());
        return store.jdbc.query("""
            SELECT payload FROM factory_schedule_reviews WHERE id=? AND owner=? AND kind=?
            AND (?=0 OR published_at IS NULL)
            """,(r,n)->json.readValue(r.getString(1),type),id,user,kind,openOnly?1:0).stream().findFirst().orElse(null);
    }

    void publish(String id) {
        state(store.jdbc.update("UPDATE factory_schedule_reviews SET published_at=? WHERE id=? AND published_at IS NULL",
            store.now(),id)==1,"This scheduling review has already been published.");
    }
}
