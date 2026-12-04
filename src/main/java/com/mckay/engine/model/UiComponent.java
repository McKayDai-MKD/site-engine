package com.mckay.engine.model;
import java.util.List;
public record UiComponent(String componentId, String templateCode, List<Variable> defaultVariables) {
    public UiComponent(String componentId, String templateCode) {
        this(componentId, templateCode, List.of());
    }
}
