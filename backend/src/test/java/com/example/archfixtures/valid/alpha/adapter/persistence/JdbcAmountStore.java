package com.example.archfixtures.valid.alpha.adapter.persistence;

import com.example.archfixtures.valid.alpha.application.AmountStore;
import com.example.archfixtures.valid.alpha.domain.Amount;
import org.springframework.jdbc.core.JdbcTemplate;

record JdbcAmountStore(JdbcTemplate jdbc) implements AmountStore {

	@Override
	public Amount load() {
		return new Amount(jdbc.queryForObject("SELECT 1", Long.class));
	}

}
