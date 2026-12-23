package com.example.archfixtures.modulecycle.alpha;

import com.example.archfixtures.modulecycle.beta.BetaApi;

public record AlphaApi(BetaApi beta) {
}
