package com.library.model;

/**
 * Immutable summary metrics of the library catalog and circulation state.
 */
public final class LibrarySummary {
    private final int totalTitles;
    private final int availableTitles;
    private final int totalCopies;
    private final int availableCopies;
    private final int issuedCopies;
    private final int totalStudents;
    private final int activeStudents;
    private final int activeLoans;
    private final int overdueLoans;

    public LibrarySummary(
            int totalTitles,
            int availableTitles,
            int totalCopies,
            int availableCopies,
            int issuedCopies,
            int totalStudents,
            int activeStudents,
            int activeLoans,
            int overdueLoans) {
        this.totalTitles = totalTitles;
        this.availableTitles = availableTitles;
        this.totalCopies = totalCopies;
        this.availableCopies = availableCopies;
        this.issuedCopies = issuedCopies;
        this.totalStudents = totalStudents;
        this.activeStudents = activeStudents;
        this.activeLoans = activeLoans;
        this.overdueLoans = overdueLoans;
    }

    public int getTotalTitles() {
        return totalTitles;
    }

    public int getAvailableTitles() {
        return availableTitles;
    }

    public int getTotalCopies() {
        return totalCopies;
    }

    public int getAvailableCopies() {
        return availableCopies;
    }

    public int getIssuedCopies() {
        return issuedCopies;
    }

    public int getTotalStudents() {
        return totalStudents;
    }

    public int getActiveStudents() {
        return activeStudents;
    }

    public int getActiveLoans() {
        return activeLoans;
    }

    public int getOverdueLoans() {
        return overdueLoans;
    }
}
