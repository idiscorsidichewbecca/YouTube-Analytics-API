package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import java.sql.*;
import java.util.*;

/** Retain cancelled history while releasing only quizzes that never reached publication. */
public class V17__quiz_reservations_and_template extends BaseJavaMigration {
    @Override public void migrate(Context context) throws SQLException {
        apply(context.getConnection());
    }

    // Public for the H2 regression tests; Flyway supplies the production connection.
    public static void apply(Connection connection) throws SQLException {
        String schema=connection.getSchema();
        var constraints=new LinkedHashMap<String,Set<String>>();
        try(var query=connection.prepareStatement("""
            SELECT tc.constraint_name,kcu.column_name
            FROM information_schema.table_constraints tc
            JOIN information_schema.key_column_usage kcu
              ON tc.constraint_catalog=kcu.constraint_catalog
             AND tc.constraint_schema=kcu.constraint_schema
             AND tc.constraint_name=kcu.constraint_name
             AND tc.table_name=kcu.table_name
            WHERE tc.table_schema=? AND LOWER(tc.table_name)='ig_quiz'
              AND tc.constraint_type='UNIQUE'
            """)){
            query.setString(1,schema);
            try(var rs=query.executeQuery()){
                while(rs.next())constraints.computeIfAbsent(rs.getString(1),k->new HashSet<>())
                        .add(rs.getString(2).toLowerCase(Locale.ROOT));
            }
        }
        var previous=constraints.entrySet().stream().filter(e->
                e.getValue().equals(Set.of("account_id","question_hash")) ||
                e.getValue().equals(Set.of("account_id","quiz_day"))).map(Map.Entry::getKey).toList();
        if(previous.size()!=2)throw new SQLException("Expected the two V8 quiz uniqueness constraints");
        try(var s=connection.createStatement()){
            s.execute("ALTER TABLE ig_quiz ADD COLUMN reservation_key VARCHAR(36) DEFAULT 'ACTIVE' NOT NULL");
            // Install replacement constraints before removing the old constraints.
            s.execute("ALTER TABLE ig_quiz ADD CONSTRAINT ig_quiz_active_question UNIQUE(account_id,question_hash,reservation_key)");
            s.execute("ALTER TABLE ig_quiz ADD CONSTRAINT ig_quiz_active_day UNIQUE(account_id,quiz_day,reservation_key)");
            for(String constraint:previous)
                s.execute("ALTER TABLE ig_quiz DROP CONSTRAINT \""+constraint.replace("\"","\"\"")+"\"");
            s.execute("""
                UPDATE ig_quiz SET reservation_key=id
                WHERE batch_id IN (SELECT id FROM ig_quiz_batch WHERE status='CANCELLED')
                  AND EXISTS (SELECT 1 FROM ig_quiz_story s WHERE s.quiz_id=ig_quiz.id)
                  AND NOT EXISTS (SELECT 1 FROM ig_quiz_story s WHERE s.quiz_id=ig_quiz.id AND s.status<>'CANCELLED')
                """);
            s.execute("""
                CREATE TABLE ig_quiz_template (
                    account_id VARCHAR(64) PRIMARY KEY,
                    image_data TEXT NOT NULL,
                    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
                )
                """);
        }
    }
}
