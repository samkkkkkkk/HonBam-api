package com.example.HonBam.Chat.room;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 채팅 메시지 저장 경로에서 발생했던 InnoDB 락 문제를 재현하고, 그 증거를 파일로 남긴다.
 *
 * <p>교착을 일으킨 과거 구조는 이미 코드에서 사라졌으므로, Spring 없이 JDBC 연결을 직접 열어
 * 트랜잭션 실행 순서를 고정한다. 그래서 스레드 타이밍과 상관없이 매번 같은 결과가 나온다.
 *
 * <ul>
 *   <li>01: 개선 전 구조 — 한 트랜잭션에서 메시지 INSERT 후 chat_room UPDATE → Deadlock(1213)</li>
 *   <li>02: REQUIRES_NEW 시도 — 바깥 트랜잭션이 INSERT 후 대기, 새 트랜잭션이 UPDATE → Lock wait timeout(1205)</li>
 *   <li>03: 개선 후 구조 — INSERT를 먼저 커밋한 뒤 UPDATE → 교착 없이 순서대로 처리</li>
 * </ul>
 *
 * <p>결과 파일: {@code build/lock-evidence/}
 * <p>실행: Docker가 켜진 상태에서 {@code ./gradlew test --tests '*ChatRoomLockEvidenceTest'}
 */
@Testcontainers
class ChatRoomLockEvidenceTest {

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0")
            .withDatabaseName("honbam_lock")
            // SHOW ENGINE INNODB STATUS(PROCESS 권한)와 performance_schema 조회를 위해 root 사용
            .withUsername("root")
            .withPassword("test");

    private static final Path EVIDENCE_DIR = Paths.get("build", "lock-evidence");

    private static final long ROOM_ID = 1L;
    private static final int ER_LOCK_DEADLOCK = 1213;
    private static final int ER_LOCK_WAIT_TIMEOUT = 1205;

    private static final String S_LOCK = "S,REC_NOT_GAP";
    private static final String X_LOCK = "X,REC_NOT_GAP";

    /** 개선 전 · REQUIRES_NEW 시점의 갱신 쿼리 (JPA dirty checking / c35793b의 JPQL과 같은 형태) */
    private static final String UPDATE_ROOM_PLAIN =
            "UPDATE chat_room SET last_message = ?, last_message_time = NOW(6), last_message_id = ? " +
            "WHERE id = ?";

    /** 현재 구조의 조건부 갱신 쿼리 (ChatRoomRepository.updateLastMessage) */
    private static final String UPDATE_ROOM_CONDITIONAL =
            "UPDATE chat_room SET last_message = ?, last_message_time = NOW(6), last_message_id = ? " +
            "WHERE id = ? AND (last_message_id IS NULL OR last_message_id < ?)";

    private ExecutorService executor;

    @BeforeEach
    void setUp() throws SQLException {
        executor = Executors.newSingleThreadExecutor();

        // 엔티티(ChatRoom, ChatMessage) 매핑과 같은 컬럼 · FK 구성
        try (Connection c = open(); Statement st = c.createStatement()) {
            st.execute("DROP TABLE IF EXISTS chat_message");
            st.execute("DROP TABLE IF EXISTS chat_room");
            st.execute("CREATE TABLE chat_room (" +
                    " id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY," +
                    " room_uuid VARCHAR(36) NOT NULL UNIQUE," +
                    " custom_name VARCHAR(255)," +
                    " owner_id VARCHAR(36) NOT NULL," +
                    " created_at DATETIME(6) NOT NULL," +
                    " last_message TEXT," +
                    " last_message_time DATETIME(6)," +
                    " last_message_id BIGINT," +
                    " is_direct BIT NOT NULL," +
                    " is_open BIT NOT NULL," +
                    " allow_join_all BIT NOT NULL" +
                    ") ENGINE=InnoDB");
            st.execute("CREATE TABLE chat_message (" +
                    " id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY," +
                    " room_id BIGINT NOT NULL," +
                    " sender_id VARCHAR(36) NOT NULL," +
                    " sender_name VARCHAR(255) NOT NULL," +
                    " message_type VARCHAR(20) NOT NULL," +
                    " content TEXT," +
                    " `timestamp` DATETIME(6)," +
                    " CONSTRAINT fk_chat_message_room FOREIGN KEY (room_id) REFERENCES chat_room (id)" +
                    ") ENGINE=InnoDB");
            st.execute("INSERT INTO chat_room " +
                    "(id, room_uuid, owner_id, created_at, is_direct, is_open, allow_join_all) " +
                    "VALUES (" + ROOM_ID + ", 'room-uuid-1', 'owner-1', NOW(6), 0, 0, 0)");
        }
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    @DisplayName("[개선 전] 한 트랜잭션에서 메시지 INSERT 후 chat_room UPDATE를 동시에 하면 Deadlock이 발생한다")
    void insertThenUpdateInOneTransaction_deadlocks() throws Exception {
        try (Connection t1 = openTx(); Connection t2 = openTx(); Connection monitor = open()) {
            // 1) 두 트랜잭션이 같은 방에 메시지 INSERT → FK 검사로 부모 chat_room 행에 S 락
            long message1 = insertMessage(t1, "msg-1");
            long message2 = insertMessage(t2, "msg-2");
            List<LockRow> locksAfterInsert = chatRoomRecordLocks(monitor);

            // 2) T1이 chat_room UPDATE → X 락이 필요하지만 T2의 S 락 때문에 대기
            Future<SQLException> t1Update = executor.submit(() -> executeCatching(t1, UPDATE_ROOM_PLAIN, message1));
            waitUntilLockWait(monitor);
            List<LockWaitRow> waitsBeforeDeadlock = lockWaits(monitor);

            // 3) T2도 UPDATE → T1의 S 락을 기다림 → 서로 기다리는 순환 → InnoDB가 한쪽을 롤백
            SQLException t2Error = executeCatching(t2, UPDATE_ROOM_PLAIN, message2);
            SQLException t1Error = t1Update.get(10, TimeUnit.SECONDS);

            (t1Error == null ? t1 : t2).commit();
            (t1Error == null ? t2 : t1).rollback();

            String deadlock = latestDetectedDeadlock(monitor);

            writeEvidence("01-before-deadlock.txt",
                    "[시나리오] 개선 전 구조: 한 트랜잭션 안에서 chat_message INSERT → chat_room UPDATE, 두 트랜잭션 동시 실행",
                    section("1. 두 트랜잭션이 INSERT만 한 직후 chat_room 행 락 (performance_schema.data_locks)",
                            formatLocks(locksAfterInsert)),
                    section("2. T1 UPDATE 대기 중 락 대기 관계 (performance_schema.data_lock_waits)",
                            formatWaits(waitsBeforeDeadlock)),
                    section("3. 결과", "T1: " + describe(t1Error) + "\nT2: " + describe(t2Error)),
                    section("4. SHOW ENGINE INNODB STATUS — LATEST DETECTED DEADLOCK", deadlock));

            // INSERT만 했는데 두 트랜잭션 모두 chat_room 행에 S 락을 보유
            assertThat(locksAfterInsert).hasSize(2)
                    .allSatisfy(lock -> {
                        assertThat(lock.mode).isEqualTo(S_LOCK);
                        assertThat(lock.status).isEqualTo("GRANTED");
                        assertThat(lock.index).isEqualTo("PRIMARY");
                    });
            assertThat(locksAfterInsert.stream().map(lock -> lock.trxId).distinct()).hasSize(2);

            // T1은 X 락을 요청하고, 막고 있는 것은 T2의 S 락
            assertThat(waitsBeforeDeadlock).singleElement().satisfies(wait -> {
                assertThat(wait.requestingMode).isEqualTo(X_LOCK);
                assertThat(wait.blockingMode).isEqualTo(S_LOCK);
                assertThat(wait.table).isEqualTo("chat_room");
            });

            // 정확히 한 트랜잭션만 1213으로 롤백
            List<SQLException> errors = Stream.of(t1Error, t2Error)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toList());
            assertThat(errors).singleElement()
                    .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(ER_LOCK_DEADLOCK));

            // InnoDB 교착 기록: chat_room 행에서 S 락을 쥔 채 X 락을 기다림
            assertThat(deadlock)
                    .contains("`chat_room`")
                    .containsPattern("lock[ _]mode S locks rec but not gap")
                    .containsPattern("lock[ _]mode X locks rec but not gap waiting");
        }
    }

    @Test
    @DisplayName("[REQUIRES_NEW 시도] 바깥 트랜잭션이 INSERT 후 기다리는 동안 새 트랜잭션의 UPDATE는 Lock wait timeout이 된다")
    void requiresNewUpdateWhileOuterHoldsInsert_timesOut() throws Exception {
        try (Connection outer = openTx(); Connection inner = openTx(); Connection monitor = open()) {
            setLockWaitTimeoutSeconds(inner, 3); // 기본 50초 대신 3초로 단축

            // 1) 바깥 트랜잭션(saveMessage): 메시지 INSERT → chat_room 행에 S 락
            long messageId = insertMessage(outer, "msg-1");

            // 2) REQUIRES_NEW 트랜잭션(updateLastMessage): 바깥은 이 호출이 끝나야 커밋하므로 S 락을 놓지 않는다
            Future<SQLException> innerUpdate = executor.submit(() -> executeCatching(inner, UPDATE_ROOM_PLAIN, messageId));
            waitUntilLockWait(monitor);
            List<LockWaitRow> waits = lockWaits(monitor);

            SQLException innerError = innerUpdate.get(15, TimeUnit.SECONDS);
            inner.rollback();
            outer.rollback();

            writeEvidence("02-requires-new-lock-wait.txt",
                    "[시나리오] REQUIRES_NEW 시도: 바깥 트랜잭션이 INSERT 후 일시 중단, 새 트랜잭션이 같은 chat_room 행 UPDATE",
                    section("1. 대기 중 락 관계 (performance_schema.data_lock_waits)", formatWaits(waits)),
                    section("2. 결과", "REQUIRES_NEW 트랜잭션: " + describe(innerError)));

            // 새 트랜잭션은 X 락을 요청하고, 막는 것은 같은 요청의 바깥 트랜잭션이 쥔 S 락
            assertThat(waits).singleElement().satisfies(wait -> {
                assertThat(wait.requestingMode).isEqualTo(X_LOCK);
                assertThat(wait.blockingMode).isEqualTo(S_LOCK);
                assertThat(wait.table).isEqualTo("chat_room");
            });

            // 동시 요청이 없어도 단 1건에서 timeout → 0/100이었던 이유
            assertThat((Throwable) innerError).isNotNull();
            assertThat(innerError.getErrorCode()).isEqualTo(ER_LOCK_WAIT_TIMEOUT);
        }
    }

    @Test
    @DisplayName("[개선 후] INSERT를 먼저 커밋하면 chat_room에 S 락이 남지 않아 UPDATE가 교착 없이 순서대로 끝난다")
    void commitInsertFirst_thenUpdate_noDeadlock() throws Exception {
        try (Connection t1 = openTx(); Connection t2 = openTx(); Connection monitor = open()) {
            // 1) 메시지 INSERT 트랜잭션을 각각 먼저 커밋
            long message1 = insertMessage(t1, "msg-1");
            t1.commit();
            long message2 = insertMessage(t2, "msg-2");
            t2.commit();
            List<LockRow> locksAfterCommit = chatRoomRecordLocks(monitor);

            // 2) 이후 채팅방 갱신: T1이 X 락 보유 중이면 T2는 X 락끼리 순서대로 대기
            executeOrThrow(t1, UPDATE_ROOM_CONDITIONAL, message1);
            Future<SQLException> t2Update = executor.submit(() -> executeCatching(t2, UPDATE_ROOM_CONDITIONAL, message2));
            waitUntilLockWait(monitor);
            List<LockWaitRow> waits = lockWaits(monitor);

            t1.commit();
            SQLException t2Error = t2Update.get(10, TimeUnit.SECONDS);
            t2.commit();
            long lastMessageId = currentLastMessageId(monitor);

            writeEvidence("03-after-no-deadlock.txt",
                    "[시나리오] 개선 후 구조: chat_message INSERT 커밋 → 별도 트랜잭션에서 chat_room 조건부 UPDATE",
                    section("1. INSERT 커밋 후 chat_room 행 락", formatLocks(locksAfterCommit)),
                    section("2. 두 UPDATE가 겹칠 때 락 대기 관계", formatWaits(waits)),
                    section("3. 결과", "T2: " + describe(t2Error)
                            + "\nchat_room.last_message_id = " + lastMessageId
                            + " (마지막 메시지 ID = " + message2 + ")"));

            assertThat(locksAfterCommit).isEmpty();
            assertThat(waits).singleElement().satisfies(wait -> {
                assertThat(wait.requestingMode).isEqualTo(X_LOCK);
                assertThat(wait.blockingMode).isEqualTo(X_LOCK);
            });
            assertThat((Throwable) t2Error).isNull();
            assertThat(lastMessageId).isEqualTo(message2);
        }
    }

    // ---------------------------------------------------------------- SQL helpers

    private static Connection open() throws SQLException {
        return DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
    }

    private static Connection openTx() throws SQLException {
        Connection connection = open();
        connection.setAutoCommit(false);
        return connection;
    }

    private static long insertMessage(Connection connection, String content) throws SQLException {
        String sql = "INSERT INTO chat_message (room_id, sender_id, sender_name, message_type, content, `timestamp`) " +
                "VALUES (?, 'user-a', 'tester', 'TEXT', ?, NOW(6))";
        try (PreparedStatement ps = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, ROOM_ID);
            ps.setString(2, content);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        }
    }

    private static void executeOrThrow(Connection connection, String updateSql, long messageId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(updateSql)) {
            ps.setString(1, "preview-" + messageId);
            ps.setLong(2, messageId);
            ps.setLong(3, ROOM_ID);
            if (updateSql.equals(UPDATE_ROOM_CONDITIONAL)) {
                ps.setLong(4, messageId);
            }
            ps.executeUpdate();
        }
    }

    /** UPDATE를 실행하고, 실패하면 예외를 던지지 않고 반환한다 (성공 시 null). */
    private static SQLException executeCatching(Connection connection, String updateSql, long messageId) {
        try {
            executeOrThrow(connection, updateSql, messageId);
            return null;
        } catch (SQLException e) {
            return e;
        }
    }

    private static void setLockWaitTimeoutSeconds(Connection connection, int seconds) throws SQLException {
        try (Statement st = connection.createStatement()) {
            st.execute("SET SESSION innodb_lock_wait_timeout = " + seconds);
        }
    }

    private static long currentLastMessageId(Connection monitor) throws SQLException {
        try (Statement st = monitor.createStatement();
             ResultSet rs = st.executeQuery("SELECT last_message_id FROM chat_room WHERE id = " + ROOM_ID)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    // ---------------------------------------------------------------- lock inspection

    private static List<LockRow> chatRoomRecordLocks(Connection monitor) throws SQLException {
        String sql = "SELECT ENGINE_TRANSACTION_ID, INDEX_NAME, LOCK_MODE, LOCK_STATUS, LOCK_DATA " +
                "FROM performance_schema.data_locks " +
                "WHERE OBJECT_SCHEMA = DATABASE() AND OBJECT_NAME = 'chat_room' AND LOCK_TYPE = 'RECORD' " +
                "ORDER BY ENGINE_TRANSACTION_ID";
        List<LockRow> rows = new ArrayList<>();
        try (Statement st = monitor.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                rows.add(new LockRow(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5)));
            }
        }
        return rows;
    }

    private static List<LockWaitRow> lockWaits(Connection monitor) throws SQLException {
        String sql = "SELECT r.ENGINE_TRANSACTION_ID, r.LOCK_MODE, b.ENGINE_TRANSACTION_ID, b.LOCK_MODE, " +
                "       r.OBJECT_NAME, r.INDEX_NAME, r.LOCK_DATA " +
                "FROM performance_schema.data_lock_waits w " +
                "JOIN performance_schema.data_locks r ON r.ENGINE_LOCK_ID = w.REQUESTING_ENGINE_LOCK_ID " +
                "JOIN performance_schema.data_locks b ON b.ENGINE_LOCK_ID = w.BLOCKING_ENGINE_LOCK_ID";
        List<LockWaitRow> rows = new ArrayList<>();
        try (Statement st = monitor.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                rows.add(new LockWaitRow(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7)));
            }
        }
        return rows;
    }

    /** 다른 스레드의 UPDATE가 실제로 락 대기 상태에 들어갈 때까지 기다린다. */
    private static void waitUntilLockWait(Connection monitor) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            try (Statement st = monitor.createStatement();
                 ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM performance_schema.data_lock_waits")) {
                rs.next();
                if (rs.getInt(1) > 0) {
                    return;
                }
            }
            Thread.sleep(50);
        }
        throw new AssertionError("5초 안에 락 대기가 관찰되지 않았습니다.");
    }

    private static String latestDetectedDeadlock(Connection monitor) throws SQLException {
        String status;
        try (Statement st = monitor.createStatement();
             ResultSet rs = st.executeQuery("SHOW ENGINE INNODB STATUS")) {
            rs.next();
            status = rs.getString("Status");
        }
        int start = status.indexOf("LATEST DETECTED DEADLOCK");
        if (start < 0) {
            return "";
        }
        int end = status.indexOf("\nTRANSACTIONS\n", start);
        return end < 0 ? status.substring(start) : status.substring(start, end);
    }

    // ---------------------------------------------------------------- evidence output

    private static void writeEvidence(String fileName, String title, String... sections) throws IOException {
        StringBuilder text = new StringBuilder()
                .append(title).append('\n')
                .append("MySQL ").append(MYSQL.getDockerImageName())
                .append(", 격리 수준 REPEATABLE READ(기본값)\n\n");
        for (String section : sections) {
            text.append(section).append('\n');
        }
        Files.createDirectories(EVIDENCE_DIR);
        Path file = EVIDENCE_DIR.resolve(fileName);
        Files.write(file, text.toString().getBytes(StandardCharsets.UTF_8));
        System.out.println("[lock-evidence] " + file.toAbsolutePath());
        System.out.println(text);
    }

    private static String section(String heading, String body) {
        return "=== " + heading + " ===\n" + (body.isEmpty() ? "(없음)\n" : body + "\n");
    }

    private static String formatLocks(List<LockRow> rows) {
        return rows.stream()
                .map(r -> String.format("trx=%s index=%s mode=%s status=%s row=%s",
                        r.trxId, r.index, r.mode, r.status, r.lockData))
                .collect(Collectors.joining("\n"));
    }

    private static String formatWaits(List<LockWaitRow> rows) {
        return rows.stream()
                .map(r -> String.format("요청 trx=%s(%s) ← 차단 trx=%s(%s) | table=%s index=%s row=%s",
                        r.requestingTrx, r.requestingMode, r.blockingTrx, r.blockingMode,
                        r.table, r.index, r.lockData))
                .collect(Collectors.joining("\n"));
    }

    private static String describe(SQLException e) {
        if (e == null) {
            return "성공";
        }
        return "실패 (errorCode=" + e.getErrorCode() + ", SQLState=" + e.getSQLState() + ") " + e.getMessage();
    }

    private static final class LockRow {
        final String trxId;
        final String index;
        final String mode;
        final String status;
        final String lockData;

        LockRow(String trxId, String index, String mode, String status, String lockData) {
            this.trxId = trxId;
            this.index = index;
            this.mode = mode;
            this.status = status;
            this.lockData = lockData;
        }
    }

    private static final class LockWaitRow {
        final String requestingTrx;
        final String requestingMode;
        final String blockingTrx;
        final String blockingMode;
        final String table;
        final String index;
        final String lockData;

        LockWaitRow(String requestingTrx, String requestingMode, String blockingTrx, String blockingMode,
                    String table, String index, String lockData) {
            this.requestingTrx = requestingTrx;
            this.requestingMode = requestingMode;
            this.blockingTrx = blockingTrx;
            this.blockingMode = blockingMode;
            this.table = table;
            this.index = index;
            this.lockData = lockData;
        }
    }
}
