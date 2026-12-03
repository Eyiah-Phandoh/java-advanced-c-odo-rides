package com.amalitech.odorides.settlement;

/**
 * One control check: two figures reached by independent routes that must be equal. If they
 * differ, the job has lost, skipped or double-counted something, and the settlement is not paid.
 *
 * @param description what is being compared, as "left = right"
 * @param catches     what kind of fault a mismatch would reveal
 * @param left        the first figure
 * @param right       the second figure, reached a different way
 */
public record ReconciliationCheck(String description, String catches, long left, long right) {

    public boolean passed() {
        return left == right;
    }

    @Override
    public String toString() {
        return description + ": " + left + (passed() ? " = " : " != ") + right;
    }
}
