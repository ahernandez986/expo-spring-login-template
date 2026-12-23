package com.example.archfixtures.valid.alpha.application;

import com.example.archfixtures.valid.alpha.AlphaApi;
import org.springframework.stereotype.Service;

@Service
class TotalService implements AlphaApi {

	private final AmountStore store;

	TotalService(AmountStore store) {
		this.store = store;
	}

	@Override
	public long total() {
		return store.load().cents();
	}

}
