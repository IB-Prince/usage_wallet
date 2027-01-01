package com.usagewallet.stripe;

record CheckoutResponse(String sessionId, String url, long amountCents, long credits) {
}
