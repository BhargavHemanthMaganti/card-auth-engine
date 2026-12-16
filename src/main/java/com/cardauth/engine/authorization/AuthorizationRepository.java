package com.cardauth.engine.authorization;

import com.cardauth.engine.card.CardControls;
import com.cardauth.engine.card.CardRepository;
import com.cardauth.engine.card.CardStatus;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class AuthorizationRepository {

    /** The card as the authorization code needs it, read under a row lock. */
    public record LockedCard(
            UUID id,
            UUID companyId,
            String cardholderName,
            String last4,
            CardStatus status,
            CardControls controls,
            String companyCurrency) {
    }

    /** An authorization's money state, read under a row lock for captures, reversals, refunds, expiry. */
    public record AuthorizationRecord(
            UUID id,
            UUID cardId,
            UUID companyId,
            long amountMinor,
            String currency,
            AuthStatus status,
            long heldMinor,
            long capturedMinor,
            long refundedMinor) {
    }

    /** Everything the dashboard shows about a swipe. */
    public record AuthorizationView(
            UUID id,
            String networkAuthId,
            UUID cardId,
            String cardLast4,
            String cardholderName,
            UUID companyId,
            String companyName,
            long amountMinor,
            String currency,
            String merchantName,
            String mcc,
            String merchantCountry,
            boolean approved,
            AuthStatus status,
            DeclineReason declineReason,
            long heldMinor,
            long capturedMinor,
            long refundedMinor,
            JsonNode rulesEvaluated,
            BigDecimal decisionMs,
            Long availableAfterMinor,
            OffsetDateTime expiresAt,
            OffsetDateTime createdAt) {
    }

    public record NewAuthorization(
            UUID id,
            AuthorizationRequest request,
            boolean approved,
            DeclineReason declineReason,
            long heldMinor,
            String rulesJson,
            BigDecimal decisionMs,
            long availableAfterMinor,
            int holdExpiryDays) {
    }

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public AuthorizationRepository(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    // ---- authorize ----------------------------------------------------

    public Optional<AuthorizationResponse> findResponse(String networkAuthId) {
        return jdbc.sql("""
                        SELECT id, approved, decline_reason, available_after_minor, decision_ms
                          FROM authorizations
                         WHERE network_auth_id = :networkAuthId
                        """)
                .param("networkAuthId", networkAuthId)
                .query((rs, row) -> new AuthorizationResponse(
                        rs.getObject("id", UUID.class),
                        rs.getBoolean("approved"),
                        DeclineReason.fromDb(rs.getString("decline_reason")),
                        rs.getLong("available_after_minor"),
                        rs.getBigDecimal("decision_ms")))
                .optional();
    }

    /** Lock #1 of every swipe: the card. Two swipes on the same card are decided one at a time. */
    public Optional<LockedCard> lockCard(UUID cardId) {
        return jdbc.sql("""
                        SELECT c.id, c.company_id, c.cardholder_name, c.last4, c.status::text AS status,
                               cc.per_txn_limit_minor, cc.monthly_limit_minor, cc.allowed_mccs, cc.blocked_mccs,
                               av.currency AS company_currency
                          FROM cards c
                          LEFT JOIN card_controls cc ON cc.card_id = c.id
                          JOIN accounts av ON av.company_id = c.company_id AND av.kind = 'company_available'
                         WHERE c.id = :cardId
                           FOR UPDATE OF c
                        """)
                .param("cardId", cardId)
                .query((rs, row) -> new LockedCard(
                        rs.getObject("id", UUID.class),
                        rs.getObject("company_id", UUID.class),
                        rs.getString("cardholder_name"),
                        rs.getString("last4"),
                        CardStatus.fromDb(rs.getString("status")),
                        CardRepository.mapControls(rs),
                        rs.getString("company_currency")))
                .optional();
    }

    public long spentThisMonth(UUID cardId) {
        return jdbc.sql("SELECT spent_minor FROM card_spend_this_month WHERE card_id = :cardId")
                .param("cardId", cardId)
                .query((rs, row) -> rs.getLong("spent_minor"))
                .optional()
                .orElse(0L);
    }

    public void insert(NewAuthorization a) {
        AuthorizationRequest r = a.request();
        jdbc.sql("""
                        INSERT INTO authorizations
                            (id, network_auth_id, card_id, amount_minor, currency,
                             merchant_name, mcc, merchant_country,
                             approved, status, decline_reason, held_minor,
                             rules_evaluated, decision_ms, available_after_minor, expires_at)
                        VALUES
                            (:id, :networkAuthId, :cardId, :amount, :currency,
                             :merchantName, :mcc, :merchantCountry,
                             :approved, CAST(:status AS auth_status), :declineReason, :held,
                             CAST(:rules AS jsonb), :decisionMs, :availableAfter,
                             CASE WHEN :approved THEN now() + make_interval(days => :expiryDays) END)
                        """)
                .param("id", a.id())
                .param("networkAuthId", r.networkAuthId())
                .param("cardId", r.cardId())
                .param("amount", r.amountMinor())
                .param("currency", r.currency())
                .param("merchantName", r.merchant().name())
                .param("mcc", r.merchant().mcc())
                .param("merchantCountry", r.merchant().country())
                .param("approved", a.approved())
                .param("status", (a.approved() ? AuthStatus.APPROVED : AuthStatus.DECLINED).dbValue())
                .param("declineReason", a.declineReason() == null ? null : a.declineReason().dbValue())
                .param("held", a.heldMinor())
                .param("rules", a.rulesJson())
                .param("decisionMs", a.decisionMs())
                .param("availableAfter", a.availableAfterMinor())
                .param("expiryDays", a.holdExpiryDays())
                .update();
    }

    // ---- captures, reversals, refunds, expiry ------------------------

    private static final String SELECT_RECORD = """
            SELECT a.id, a.card_id, c.company_id, a.amount_minor, a.currency, a.status::text AS status,
                   a.held_minor, a.captured_minor, a.refunded_minor
              FROM authorizations a
              JOIN cards c ON c.id = a.card_id
            """;

    public Optional<AuthorizationRecord> lockAuthorization(UUID id) {
        return jdbc.sql(SELECT_RECORD + " WHERE a.id = :id FOR UPDATE OF a")
                .param("id", id)
                .query((rs, row) -> mapRecord(rs))
                .optional();
    }

    public Optional<AuthorizationRecord> findRecord(UUID id) {
        return jdbc.sql(SELECT_RECORD + " WHERE a.id = :id")
                .param("id", id)
                .query((rs, row) -> mapRecord(rs))
                .optional();
    }

    /** Open holds past their expiry. SKIP LOCKED lets several workers run without blocking each other. */
    public List<AuthorizationRecord> lockExpiredHolds(int limit) {
        return jdbc.sql(SELECT_RECORD + """
                         WHERE a.status IN ('approved', 'partially_captured')
                           AND a.expires_at < now()
                         ORDER BY a.expires_at
                         LIMIT :limit
                           FOR UPDATE OF a SKIP LOCKED
                        """)
                .param("limit", limit)
                .query((rs, row) -> mapRecord(rs))
                .list();
    }

    public void updateMoney(UUID id, AuthStatus status, long held, long captured, long refunded) {
        jdbc.sql("""
                        UPDATE authorizations
                           SET status = CAST(:status AS auth_status),
                               held_minor = :held,
                               captured_minor = :captured,
                               refunded_minor = :refunded,
                               updated_at = now()
                         WHERE id = :id
                        """)
                .param("status", status.dbValue())
                .param("held", held)
                .param("captured", captured)
                .param("refunded", refunded)
                .param("id", id)
                .update();
    }

    public record ClearingRecord(UUID id, UUID authorizationId, long amountMinor) {
    }

    /** {@code table} is "captures" or "refunds"; both have the same shape. */
    public Optional<ClearingRecord> findClearing(ClearingTable table, String networkId) {
        return jdbc.sql("SELECT id, authorization_id, amount_minor FROM " + table.tableName()
                        + " WHERE " + table.networkIdColumn() + " = :networkId")
                .param("networkId", networkId)
                .query((rs, row) -> new ClearingRecord(
                        rs.getObject("id", UUID.class),
                        rs.getObject("authorization_id", UUID.class),
                        rs.getLong("amount_minor")))
                .optional();
    }

    public UUID insertClearing(ClearingTable table, UUID authorizationId, String networkId,
                               long amountMinor, UUID ledgerTransactionId) {
        return jdbc.sql("INSERT INTO " + table.tableName()
                        + " (authorization_id, " + table.networkIdColumn() + ", amount_minor, ledger_transaction_id)"
                        + " VALUES (:authorizationId, :networkId, :amount, :ledgerTxnId) RETURNING id")
                .param("authorizationId", authorizationId)
                .param("networkId", networkId)
                .param("amount", amountMinor)
                .param("ledgerTxnId", ledgerTransactionId)
                .query((rs, row) -> rs.getObject("id", UUID.class))
                .single();
    }

    /** Fixed table names only, never user input. */
    public enum ClearingTable {
        CAPTURES("captures", "network_capture_id"),
        REFUNDS("refunds", "network_refund_id");

        private final String tableName;
        private final String networkIdColumn;

        ClearingTable(String tableName, String networkIdColumn) {
            this.tableName = tableName;
            this.networkIdColumn = networkIdColumn;
        }

        String tableName() {
            return tableName;
        }

        String networkIdColumn() {
            return networkIdColumn;
        }
    }

    // ---- dashboard reads ------------------------------------------------

    private static final String SELECT_VIEW = """
            SELECT a.id, a.network_auth_id, a.card_id, c.last4, c.cardholder_name, c.company_id,
                   co.name AS company_name, a.amount_minor, a.currency, a.merchant_name, a.mcc,
                   a.merchant_country, a.approved, a.status::text AS status, a.decline_reason,
                   a.held_minor, a.captured_minor, a.refunded_minor,
                   a.rules_evaluated::text AS rules_evaluated, a.decision_ms, a.available_after_minor,
                   a.expires_at, a.created_at
              FROM authorizations a
              JOIN cards c ON c.id = a.card_id
              JOIN companies co ON co.id = c.company_id
            """;

    public Optional<AuthorizationView> findView(UUID id) {
        return jdbc.sql(SELECT_VIEW + " WHERE a.id = :id")
                .param("id", id)
                .query((rs, row) -> mapView(rs))
                .optional();
    }

    /** Newest first. Filters are optional. */
    public List<AuthorizationView> recent(UUID cardId, UUID companyId, int limit) {
        StringBuilder sql = new StringBuilder(SELECT_VIEW);
        List<String> where = new ArrayList<>();
        if (cardId != null) {
            where.add("a.card_id = :cardId");
        }
        if (companyId != null) {
            where.add("c.company_id = :companyId");
        }
        if (!where.isEmpty()) {
            sql.append(" WHERE ").append(String.join(" AND ", where));
        }
        sql.append(" ORDER BY a.created_at DESC LIMIT :limit");

        JdbcClient.StatementSpec statement = jdbc.sql(sql.toString()).param("limit", limit);
        if (cardId != null) {
            statement = statement.param("cardId", cardId);
        }
        if (companyId != null) {
            statement = statement.param("companyId", companyId);
        }
        return statement.query((rs, row) -> mapView(rs)).list();
    }

    // ---- mapping --------------------------------------------------------

    private static AuthorizationRecord mapRecord(ResultSet rs) throws SQLException {
        return new AuthorizationRecord(
                rs.getObject("id", UUID.class),
                rs.getObject("card_id", UUID.class),
                rs.getObject("company_id", UUID.class),
                rs.getLong("amount_minor"),
                rs.getString("currency"),
                AuthStatus.fromDb(rs.getString("status")),
                rs.getLong("held_minor"),
                rs.getLong("captured_minor"),
                rs.getLong("refunded_minor"));
    }

    private AuthorizationView mapView(ResultSet rs) throws SQLException {
        long availableAfter = rs.getLong("available_after_minor");
        Long availableAfterOrNull = rs.wasNull() ? null : availableAfter;
        return new AuthorizationView(
                rs.getObject("id", UUID.class),
                rs.getString("network_auth_id"),
                rs.getObject("card_id", UUID.class),
                rs.getString("last4"),
                rs.getString("cardholder_name"),
                rs.getObject("company_id", UUID.class),
                rs.getString("company_name"),
                rs.getLong("amount_minor"),
                rs.getString("currency"),
                rs.getString("merchant_name"),
                rs.getString("mcc"),
                rs.getString("merchant_country"),
                rs.getBoolean("approved"),
                AuthStatus.fromDb(rs.getString("status")),
                DeclineReason.fromDb(rs.getString("decline_reason")),
                rs.getLong("held_minor"),
                rs.getLong("captured_minor"),
                rs.getLong("refunded_minor"),
                readJson(rs.getString("rules_evaluated")),
                rs.getBigDecimal("decision_ms"),
                availableAfterOrNull,
                rs.getObject("expires_at", OffsetDateTime.class),
                rs.getObject("created_at", OffsetDateTime.class));
    }

    private JsonNode readJson(String text) {
        try {
            return json.readTree(text);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored rules_evaluated is not valid JSON", e);
        }
    }
}
