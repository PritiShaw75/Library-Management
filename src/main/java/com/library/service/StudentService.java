package com.library.service;

import com.library.exception.LibraryException;
import com.library.model.Student;
import com.library.model.StudentStatus;
import com.library.security.SecurityContext;

import java.math.BigDecimal;
import java.util.List;

/**
 * Student patron management service including profile updates, status control, and fine settlement.
 */
public interface StudentService {
    Student registerStudent(
            SecurityContext context,
            String studentId,
            String fullName,
            String email,
            String phone,
            String department,
            int enrollmentYear,
            int maxBorrowLimit) throws LibraryException;

    Student updateStudentDetails(
            SecurityContext context,
            String studentId,
            String fullName,
            String email,
            String phone,
            String department,
            int enrollmentYear,
            int maxBorrowLimit) throws LibraryException;

    Student changeStudentStatus(SecurityContext context, String studentId, StudentStatus newStatus)
            throws LibraryException;

    Student payFine(SecurityContext context, String studentId, BigDecimal paymentAmount) throws LibraryException;

    void removeStudent(SecurityContext context, String studentId) throws LibraryException;

    Student getStudentById(SecurityContext context, String studentId) throws LibraryException;

    List<Student> searchStudents(SecurityContext context, String keyword) throws LibraryException;

    List<Student> getAllStudents(SecurityContext context) throws LibraryException;
}
