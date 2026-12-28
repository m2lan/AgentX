package com.agentx.platform.protocol;

import java.util.List;

public record ToolCatalogView(List<Item> items) {

    public record Item(String name, String source, boolean readOnly, boolean bindable) {
    }
}
