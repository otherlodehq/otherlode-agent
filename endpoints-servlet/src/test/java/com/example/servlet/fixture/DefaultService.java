package com.example.servlet.fixture;

import jakarta.servlet.Servlet;
import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import java.io.IOException;
import jakarta.servlet.ServletException;

public interface DefaultService extends Servlet {
    @Override
    default void init(ServletConfig config) {}

    @Override
    default ServletConfig getServletConfig() {
        return null;
    }

    @Override
    default String getServletInfo() {
        return "";
    }

    @Override
    default void destroy() {}

    @Override
    default void service(ServletRequest request, ServletResponse response) throws ServletException, IOException {
        response.setContentType("text/plain");
        response.getWriter().write("default");
    }

    interface Narrowed extends DefaultService {
        @Override
        default void service(ServletRequest request, ServletResponse response) throws ServletException, IOException {
            DefaultService.super.service(request, response);
        }
    }

    class Inheriting implements DefaultService {}

    class InheritingNarrowed extends Inheriting implements Narrowed {}
}
