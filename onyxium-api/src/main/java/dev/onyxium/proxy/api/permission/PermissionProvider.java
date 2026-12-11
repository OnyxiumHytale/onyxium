package dev.onyxium.proxy.api.permission;

import java.util.UUID;

/// Checks proxy permissions for verified player UUIDs. Implementations must be
/// thread-safe. Different players can run commands concurrently.
@FunctionalInterface
public interface PermissionProvider {

	boolean hasPermission(UUID player, String permission);

}
