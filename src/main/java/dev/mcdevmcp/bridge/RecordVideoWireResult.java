package dev.mcdevmcp.bridge;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonSubTypes.Type;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonTypeInfo.As;
import com.fasterxml.jackson.annotation.JsonTypeInfo.Id;

/**
 * The closed provider union for video recording. The {@code mode} value is
 * protocol metadata, not Java type metadata.
 */
@JsonTypeInfo(use = Id.NAME, include = As.PROPERTY, property = "mode")
@JsonSubTypes({@Type(value = RecordVideoGridWireResult.class, name = "grid"), @Type(value = RecordVideoFramesWireResult.class, name = "frames")})
public sealed interface RecordVideoWireResult permits RecordVideoGridWireResult, RecordVideoFramesWireResult {
}