package com.mckay.engine.datasource;
public class StrapiQueryException extends RuntimeException {
    public StrapiQueryException(String message) { super(message); }
    public StrapiQueryException(String message, Throwable cause) { super(message, cause); }
}
