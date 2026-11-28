package me.txmc.lvq;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Insertion-ordered queue of players. Adds and removes are O(1); callers that need every
 * player's position should iterate {@link #getUUIDsInQueue()} and use the index instead of
 * calling {@link #getQueuePosition(UUID)} per player.
 */
public class PlayerQueue {
    private final LinkedHashSet<UUID> order = new LinkedHashSet<>();
    private final Set<UUID> members = ConcurrentHashMap.newKeySet();
    private final Object lock = new Object();

    public void addToQueue(UUID uuid) {
        synchronized (lock) {
            if (order.add(uuid)) members.add(uuid);
        }
    }

    /** Moves a player to the back of the queue, adding them if they are not queued. */
    public void moveToBack(UUID uuid) {
        synchronized (lock) {
            order.remove(uuid);
            order.add(uuid);
            members.add(uuid);
        }
    }

    public int getQueuePosition(UUID uuid) {
        if (!members.contains(uuid)) return -1;
        synchronized (lock) {
            int position = 1;
            for (UUID queued : order) {
                if (queued.equals(uuid)) return position;
                position++;
            }
            return -1;
        }
    }

    public void removeFromQueue(UUID uuid) {
        synchronized (lock) {
            if (order.remove(uuid)) members.remove(uuid);
        }
    }

    public boolean isInQueue(UUID uuid) {
        return members.contains(uuid);
    }

    public List<UUID> getUUIDsInQueue() {
        synchronized (lock) {
            return new ArrayList<>(order);
        }
    }

    public int queueLength() {
        return members.size();
    }
}
