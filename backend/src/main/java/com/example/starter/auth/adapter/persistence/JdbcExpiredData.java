package com.example.starter.auth.adapter.persistence;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.example.starter.auth.application.ExpiredData;
import com.example.starter.auth.application.ExpiredRows;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Rows in use are skipped instead of awaited: waiting for a login could end in a deadlock, and the
 * next purge finds them again.
 */
@Repository
class JdbcExpiredData implements ExpiredData {

	private static final String DELETE_EVENTS = """
			WITH expired AS MATERIALIZED (
			    SELECT id FROM security_events WHERE occurred_at <= :limit LIMIT :maximum FOR UPDATE SKIP LOCKED
			)
			DELETE FROM security_events WHERE id IN (SELECT id FROM expired)
			RETURNING id
			""";

	private static final String DELETE_CODES = """
			WITH expired AS MATERIALIZED (
			    SELECT id FROM login_codes WHERE expires_at <= :limit LIMIT :maximum FOR UPDATE SKIP LOCKED
			)
			DELETE FROM login_codes WHERE id IN (SELECT id FROM expired)
			RETURNING id
			""";

	private static final String DELETE_REQUESTS = """
			WITH expired AS MATERIALIZED (
			    SELECT id FROM reauthentication_requests WHERE expires_at <= :limit LIMIT :maximum FOR UPDATE SKIP LOCKED
			)
			DELETE FROM reauthentication_requests WHERE id IN (SELECT id FROM expired)
			RETURNING id
			""";

	private static final String DELETE_PERMISSIONS = """
			WITH expired AS MATERIALIZED (
			    SELECT id FROM reauthentication_permissions WHERE expires_at <= :limit LIMIT :maximum FOR UPDATE SKIP LOCKED
			)
			DELETE FROM reauthentication_permissions WHERE id IN (SELECT id FROM expired)
			RETURNING id
			""";

	private static final String DELETE_SESSIONS = """
			WITH ended AS MATERIALIZED (
			    SELECT id FROM sessions WHERE revoked_at <= :limit OR expires_at <= :limit
			    LIMIT :maximum FOR UPDATE SKIP LOCKED
			)
			DELETE FROM sessions WHERE id IN (SELECT id FROM ended)
			RETURNING id
			""";

	/**
	 * Only after its sessions, which are deleted first: closing one locks it before its event
	 * needs the user, so the opposite order could end in a deadlock. A demo never gets a new session.
	 */
	private static final String DELETE_DEMOS = """
			WITH expired AS MATERIALIZED (
			    SELECT id FROM users u WHERE is_demo AND expires_at <= :limit
			      AND NOT EXISTS (SELECT FROM sessions s WHERE s.user_id = u.id)
			    LIMIT :maximum FOR UPDATE SKIP LOCKED
			)
			DELETE FROM users WHERE id IN (SELECT id FROM expired)
			RETURNING id
			""";

	private final JdbcClient jdbc;

	JdbcExpiredData(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public List<UUID> delete(ExpiredRows rows, Instant limit, int maximum) {
		return switch (rows) {
			case SECURITY_EVENTS -> delete(DELETE_EVENTS, limit, maximum);
			case LOGIN_CODES -> delete(DELETE_CODES, limit, maximum);
			case REAUTHENTICATION_REQUESTS -> delete(DELETE_REQUESTS, limit, maximum);
			case REAUTHENTICATION_PERMISSIONS -> delete(DELETE_PERMISSIONS, limit, maximum);
			case SESSIONS -> delete(DELETE_SESSIONS, limit, maximum);
			case DEMO_USERS -> delete(DELETE_DEMOS, limit, maximum);
			case UNFINISHED_USERS -> deleteUnfinishedUsers(limit, maximum);
		};
	}

	private List<UUID> delete(String sql, Instant limit, int maximum) {
		return jdbc.sql(sql)
			.param("limit", limit.atOffset(ZoneOffset.UTC))
			.param("maximum", maximum)
			.query(UUID.class)
			.list();
	}

	/**
	 * Locks the identity too, because a login updates it before it touches the user. Any code or
	 * session keeps the user, even an expired one: a simultaneous exchange may be using it.
	 * <p>
	 * Two statements: the second one starts after the locks, so it sees a code or a session that a
	 * login has just committed.
	 */
	private List<UUID> deleteUnfinishedUsers(Instant limit, int maximum) {
		List<UUID> locked = jdbc.sql("""
				SELECT u.id FROM users u
				JOIN user_identities i ON i.user_id = u.id
				WHERE NOT u.is_demo AND u.privacy_notice_version IS NULL AND u.created_at <= :limit
				  AND NOT EXISTS (SELECT FROM login_codes c WHERE c.user_id = u.id)
				  AND NOT EXISTS (SELECT FROM sessions s WHERE s.user_id = u.id)
				LIMIT :maximum
				FOR UPDATE OF u, i SKIP LOCKED
				""")
			.param("limit", limit.atOffset(ZoneOffset.UTC))
			.param("maximum", maximum)
			.query(UUID.class)
			.list();
		if (locked.isEmpty()) {
			return locked;
		}
		return jdbc.sql("""
				DELETE FROM users u
				WHERE u.id IN (:locked)
				  AND NOT EXISTS (SELECT FROM login_codes c WHERE c.user_id = u.id)
				  AND NOT EXISTS (SELECT FROM sessions s WHERE s.user_id = u.id)
				RETURNING u.id
				""").param("locked", locked).query(UUID.class).list();
	}

}
