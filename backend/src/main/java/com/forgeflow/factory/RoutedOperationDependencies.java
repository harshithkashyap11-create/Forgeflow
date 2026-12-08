package com.forgeflow.factory;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

final class RoutedOperationDependencies {
    private RoutedOperationDependencies() {}

    static boolean cutting(ProductCatalogue.Operation operation) {
        return "CUTTING".equals(operation.skill());
    }

    static String problem(List<ProductCatalogue.Operation> operations) {
        var cuttingOperations = operations.stream().filter(RoutedOperationDependencies::cutting)
            .map(ProductCatalogue.Operation::code).collect(Collectors.toSet());
        if (cuttingOperations.isEmpty()) return "Include a CUTTING operation to reconcile the product's material.";
        for (var operation : operations) {
            if (!cutting(operation)) continue;
            for (var predecessor : operation.dependsOn()) {
                if (!cuttingOperations.contains(predecessor)) {
                    return "Cutting operation " + operation.code() + " cannot depend on " + predecessor
                        + ". Shared bar output must be reconciled before non-cutting operations can start.";
                }
            }
        }
        return null;
    }

    static List<String> cuttingKeys(Iterable<ProductEnquiries.Detail> orders) {
        var keys = new ArrayList<String>();
        for (var order : orders) {
            for (var operation : order.operations()) {
                if (cutting(operation)) keys.add(key(order.id(), operation.code()));
            }
        }
        return keys;
    }

    static Set<String> predecessors(long orderId, ProductCatalogue.Operation operation, List<String> batchCutting) {
        var predecessors = new LinkedHashSet<String>();
        operation.dependsOn().forEach(predecessor -> predecessors.add(key(orderId, predecessor)));
        if (!cutting(operation)) predecessors.addAll(batchCutting);
        return predecessors;
    }

    static String key(long orderId, String operation) {
        return orderId + "/" + operation;
    }
}
