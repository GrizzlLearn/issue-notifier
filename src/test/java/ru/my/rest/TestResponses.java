package ru.my.rest;

import jakarta.ws.rs.core.Response;

final class TestResponses {
    private TestResponses() {}

    static int status(Response response) {
        try (response) {
            return response.getStatus();
        }
    }

    static Object entity(Response response) {
        try (response) {
            return response.getEntity();
        }
    }
}
