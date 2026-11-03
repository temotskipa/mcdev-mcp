package dev.mcdevmcp.bridge.payload;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import dev.mcdevmcp.bridge.BridgePayload;

@JsonInclude(Include.NON_NULL)
public value record LookedAtEntityPayload(Double range) implements BridgePayload {
}