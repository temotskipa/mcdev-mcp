open module dev.mcdevmcp {
    requires dev.mcdevmcp.mcp.tool.api;
    requires dev.mcdevmcp.storage.model;
    requires io.modelcontextprotocol.sdk.mcp.core;
    requires io.modelcontextprotocol.sdk.mcp.json.jackson3;
    requires jakarta.servlet;
    requires org.eclipse.jetty.ee11.servlet;
    requires org.eclipse.jetty.server;
    requires org.eclipse.jetty.util;
    requires info.picocli;
    requires org.jetbrains.java.decompiler;
    requires net.fabricmc.tinyremapper;
    requires net.fabricmc.mappingio;
    requires org.slf4j;
    requires org.slf4j.nop;
    requires static org.jspecify;
    requires java.net.http;
    requires java.naming;
    requires java.logging;
    requires java.management;
    requires java.compiler;
    requires jdk.compiler;
    requires jdk.management;
}
