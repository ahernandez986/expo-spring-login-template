package com.example.archfixtures.modulecycle.beta;

import com.example.archfixtures.modulecycle.alpha.AlphaApi;

public record BetaApi(AlphaApi alpha) {
}
