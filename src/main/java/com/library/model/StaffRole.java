package com.library.model;

/**
 * Staff authorization roles controlling catalog, circulation, student, and admin actions.
 */
public enum StaffRole {
    ADMIN("Administrator", true, true, true, true),
    LIBRARIAN("Librarian", false, true, true, true),
    ASSISTANT("Library Assistant", false, false, true, false);

    private final String displayName;
    private final boolean manageStaff;
    private final boolean manageCatalogAndStudents;
    private final boolean circulateBooks;
    private final boolean viewAuditAndExport;

    StaffRole(
            String displayName,
            boolean manageStaff,
            boolean manageCatalogAndStudents,
            boolean circulateBooks,
            boolean viewAuditAndExport) {
        this.displayName = displayName;
        this.manageStaff = manageStaff;
        this.manageCatalogAndStudents = manageCatalogAndStudents;
        this.circulateBooks = circulateBooks;
        this.viewAuditAndExport = viewAuditAndExport;
    }

    public String getDisplayName() {
        return displayName;
    }

    public boolean canManageStaff() {
        return manageStaff;
    }

    public boolean canManageCatalogAndStudents() {
        return manageCatalogAndStudents;
    }

    public boolean canCirculateBooks() {
        return circulateBooks;
    }

    public boolean canViewAuditAndExport() {
        return viewAuditAndExport;
    }
}
