package ua.obs.ticket.application;

import java.util.UUID;
import ua.obs.ticket.persistence.entity.Manager;

public record ManagerView(UUID id, UUID groupId, String name, String email, boolean active,
                          boolean onVacation, Integer maxConcurrentTickets) {
    public static ManagerView from(Manager manager) {
        return new ManagerView(manager.getId(), manager.getGroupId(), manager.getName(), manager.getEmail(),
                manager.isActive(), manager.isOnVacation(), manager.getMaxConcurrentTickets());
    }
}
