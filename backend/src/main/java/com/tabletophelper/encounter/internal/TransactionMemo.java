package com.tabletophelper.encounter.internal;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.function.Supplier;

/**
 * What a command reads more than once and can't change while it runs, kept with its transaction until it completes
 * (D246 phase 5), as {@link MapPositions#cached} keeps the board: a spell's lasting area, read for each Spell Effect on
 * every turn change, token move and response. Nothing outlives the transaction, so a DM's edit or a data load is seen by
 * the next one. Outside a transaction it is read each time.
 */
final class TransactionMemo {

    private TransactionMemo() {
    }

    /**
     * The value kept under the key in this transaction, read with the supplier the first time.
     *
     * @param key a value of a type private to its caller, so no two callers' keys meet
     */
    @SuppressWarnings("unchecked")
    static <T> T get(Object key, Supplier<T> read) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return read.get();
        }
        Object found = TransactionSynchronizationManager.getResource(key);
        if (found != null) {
            return (T) found;
        }
        T value = read.get();
        if (value == null) {
            return null;
        }
        TransactionSynchronizationManager.bindResource(key, value);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                TransactionSynchronizationManager.unbindResourceIfPossible(key);
            }
        });
        return value;
    }
}
