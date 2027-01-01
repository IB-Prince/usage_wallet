package com.usagewallet.wallet;

import java.util.List;

/** Pass nextBefore as the "before" parameter to get the next page. It is null on the last page. */
record HistoryResponse(List<TransactionResponse> items, Long nextBefore) {
}
