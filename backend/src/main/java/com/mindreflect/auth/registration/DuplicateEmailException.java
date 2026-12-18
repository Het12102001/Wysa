package com.mindreflect.auth.registration;

public class DuplicateEmailException extends RuntimeException {

    public DuplicateEmailException() {
        super("This email address is already registered.");
    }
}
