package com.cardauth.engine.card;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class CardRepository {

    private static final String SELECT_CARD = """
            SELECT c.id, c.company_id, c.cardholder_name, c.last4, c.status::text AS status, c.created_at,
                   cc.per_txn_limit_minor, cc.monthly_limit_minor, cc.allowed_mccs, cc.blocked_mccs,
                   COALESCE(s.spent_minor, 0) AS spent_minor
              FROM cards c
              LEFT JOIN card_controls cc ON cc.card_id = c.id
              LEFT JOIN card_spend_this_month s ON s.card_id = c.id
            """;

    private final JdbcClient jdbc;

    public CardRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public UUID insert(UUID companyId, String cardholderName, String last4) {
        UUID id = jdbc.sql("""
                        INSERT INTO cards (company_id, cardholder_name, last4)
                        VALUES (:companyId, :name, :last4)
                        RETURNING id
                        """)
                .param("companyId", companyId)
                .param("name", cardholderName)
                .param("last4", last4)
                .query((rs, row) -> rs.getObject("id", UUID.class))
                .single();
        jdbc.sql("INSERT INTO card_controls (card_id) VALUES (:id)").param("id", id).update();
        return id;
    }

    public Optional<Card> find(UUID id) {
        return jdbc.sql(SELECT_CARD + " WHERE c.id = :id")
                .param("id", id)
                .query((rs, row) -> map(rs))
                .optional();
    }

    public List<Card> findByCompany(UUID companyId) {
        return jdbc.sql(SELECT_CARD + " WHERE c.company_id = :companyId ORDER BY c.created_at")
                .param("companyId", companyId)
                .query((rs, row) -> map(rs))
                .list();
    }

    /** Locks the card row. Returns the current status, or empty if there's no such card. */
    public Optional<CardStatus> lockStatus(UUID id) {
        return jdbc.sql("SELECT status::text AS status FROM cards WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query((rs, row) -> CardStatus.fromDb(rs.getString("status")))
                .optional();
    }

    public void updateStatus(UUID id, CardStatus status) {
        jdbc.sql("UPDATE cards SET status = CAST(:status AS card_status) WHERE id = :id")
                .param("status", status.dbValue())
                .param("id", id)
                .update();
    }

    public void updateControls(UUID id, CardControls controls) {
        jdbc.sql("""
                        UPDATE card_controls
                           SET per_txn_limit_minor = :perTxn,
                               monthly_limit_minor = :monthly,
                               allowed_mccs = CAST(:allowed AS char(4)[]),
                               blocked_mccs = CAST(:blocked AS char(4)[]),
                               updated_at = now()
                         WHERE card_id = :id
                        """)
                .param("perTxn", controls.perTxnLimitMinor())
                .param("monthly", controls.monthlyLimitMinor())
                .param("allowed", toPgArray(controls.allowedMccs()))
                .param("blocked", toPgArray(controls.blockedMccs()))
                .param("id", id)
                .update();
    }

    // ---- mapping helpers (also used by the authorization code) ----------

    static Card map(ResultSet rs) throws SQLException {
        return new Card(
                rs.getObject("id", UUID.class),
                rs.getObject("company_id", UUID.class),
                rs.getString("cardholder_name"),
                rs.getString("last4"),
                CardStatus.fromDb(rs.getString("status")),
                mapControls(rs),
                rs.getLong("spent_minor"),
                rs.getObject("created_at", OffsetDateTime.class));
    }

    public static CardControls mapControls(ResultSet rs) throws SQLException {
        return new CardControls(
                nullableLong(rs, "per_txn_limit_minor"),
                nullableLong(rs, "monthly_limit_minor"),
                stringList(rs.getArray("allowed_mccs")),
                stringList(rs.getArray("blocked_mccs")));
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static List<String> stringList(Array array) throws SQLException {
        if (array == null) {
            return null;
        }
        Object[] values = (Object[]) array.getArray();
        return Arrays.stream(values).map(v -> v.toString().trim()).toList();
    }

    /**
     * Postgres array literal, e.g. {@code {5734,5817}}. Safe because CardControls
     * already guarantees every value is exactly four digits.
     */
    private static String toPgArray(List<String> values) {
        return values == null ? null : "{" + String.join(",", values) + "}";
    }
}
