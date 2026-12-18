package org.example;

import java.util.*;
import java.util.function.Consumer;

public class CineVaultDomain {

    // Without ID, inmutable, autovalidate, combinable
    public record Money(double amount, String currency) {
        public Money {
            if (amount < 0) throw new IllegalArgumentException("Money amount cannot be negative.");
            if (currency == null || currency.isBlank()) throw new IllegalArgumentException("Currency required.");
            currency = currency.trim().toUpperCase();
        }

        public Money add(Money other) {
            if (!this.currency.equals(other.currency)) {
                throw new IllegalArgumentException("Cannot combine different currencies.");
            }
            return new Money(this.amount + other.amount, this.currency);
        }

        @Override public String toString() { return String.format(Locale.US, "%.2f %s", amount, currency); }
    }

    public record Seat(String row, int number) {
        public Seat {
            if (row == null || row.isBlank()) throw new IllegalArgumentException("Row is required.");
            if (number <= 0) throw new IllegalArgumentException("Seat number must be > 0.");
            row = row.trim().toUpperCase();
        }

        @Override public String toString() { return row + number; }
    }

    //DOMAIN EVENTS
    // inmutables instanced that have taken place inside the domain
    public interface DomainEvent {}
    public record SeatReservedEvent(String screeningId, String customerId, Seat seat, Money price) implements DomainEvent {}
    public record ScreeningSoldOutEvent(String screeningId) implements DomainEvent {}

    //DOMAIN SERVICE
    public static class PricingService {
        public Money calculatePrice(Money basePrice, boolean isMember) {
            double finalAmount = isMember ? basePrice.amount() * 0.80 : basePrice.amount(); // 20% dto socio
            return new Money(finalAmount, basePrice.currency());
        }
    }

    //ENTITY
    // Contains a local ID (UUID) inside the Aggregate Screening
    public static class Ticket {
        private final UUID id = UUID.randomUUID();
        private final String customerId; // Referencia a otro agregado por ID
        private final Seat seat;
        private final Money price;

        public Ticket(String customerId, Seat seat, Money price) {
            this.customerId = customerId;
            this.seat = seat;
            this.price = price;
        }

        public Seat getSeat() { return seat; }
        public Money getPrice() { return price; }

        @Override
        public String toString() {
            return String.format("Entity:Ticket[localId=%s | seat=%s | customer=%s | price=%s]",
                    id.toString().substring(0, 6), seat, customerId, price);
        }
    }

    //AGGREGATE ROOT
    // Entity with global identity
    public static class Screening {
        private final String id;          // Global identity
        private final String movieTitle;
        private final int maxCapacity;
        private final Money basePrice;
        private int version = 1;          // The version is used to make sure that two users can't buy the same ticket (is demonstrated in option 4 in the main switch)

        private final List<Ticket> tickets = new ArrayList<>();
        private final List<DomainEvent> events = new ArrayList<>();

        Screening(String id, String movieTitle, int maxCapacity, Money basePrice) {
            this.id = id;
            this.movieTitle = movieTitle;
            this.maxCapacity = maxCapacity;
            this.basePrice = basePrice;
        }


        public void reserveSeat(String customerId, Seat seat, PricingService pricing, boolean isMember) {
            if (customerId == null || customerId.isBlank()) {
                throw new IllegalArgumentException("Customer ID is required.");
            }
            if (tickets.size() >= maxCapacity) {
                throw new IllegalStateException("Max capacity reached (" + maxCapacity + "/" + maxCapacity + ").");
            }
            if (tickets.stream().anyMatch(t -> t.getSeat().equals(seat))) {
                throw new IllegalArgumentException("Seat " + seat + " is already taken.");
            }

            Money finalPrice = pricing.calculatePrice(basePrice, isMember);
            tickets.add(new Ticket(customerId.trim(), seat, finalPrice));

            events.add(new SeatReservedEvent(this.id, customerId.trim(), seat, finalPrice));
            if (tickets.size() == maxCapacity) {
                events.add(new ScreeningSoldOutEvent(this.id));
            }
        }

        public Money getTotalRevenue() {
            return tickets.stream().map(Ticket::getPrice).reduce(new Money(0, basePrice.currency()), Money::add);
        }

        public List<Ticket> getTicketsCopy() { return List.copyOf(tickets); }

        public List<DomainEvent> pullEvents() {
            var copy = List.copyOf(events);
            events.clear();
            return copy;
        }

        public String getId() { return id; }
        public String getMovieTitle() { return movieTitle; }
        public int getMaxCapacity() { return maxCapacity; }
        public Money getBasePrice() { return basePrice; }
        public int getVersion() { return version; }
        public void nextVersion() { this.version++; }
    }

    //FACTORY
    public static class ScreeningFactory {
        public static Screening create(String id, String movieTitle, int capacity, double priceEur) {
            if (capacity <= 0) throw new IllegalArgumentException("Capacity must be > 0.");
            return new Screening(id, movieTitle, capacity, new Money(priceEur, "EUR"));
        }
    }

    // REPOSITORY
    public static class ScreeningRepository {
        private final Map<String, Screening> db = new HashMap<>();
        private final Map<String, Integer> dbVersions = new HashMap<>();

        public Screening findById(String id) { return db.get(id); }

        public void save(Screening s, int expectedVersion) {
            Integer currentVersion = dbVersions.get(s.getId());
            if (currentVersion != null && currentVersion != expectedVersion) {
                throw new ConcurrentModificationException(
                        "Expected version v" + expectedVersion + ", but DB is at v" + currentVersion + ".");
            }
            s.nextVersion();
            db.put(s.getId(), s);
            dbVersions.put(s.getId(), s.getVersion());
        }
    }

    public static class EventDispatcher {
        private final Map<Class<?>, List<Consumer<DomainEvent>>> handlers = new HashMap<>();

        public <T extends DomainEvent> void register(Class<T> type, Consumer<T> handler) {
            handlers.computeIfAbsent(type, k -> new ArrayList<>())
                    .add(ev -> handler.accept(type.cast(ev)));
        }

        public void dispatch(List<DomainEvent> events) {
            for (DomainEvent ev : events) {
                for (var h : handlers.getOrDefault(ev.getClass(), List.of())) {
                    h.accept(ev);
                }
            }
        }
    }
}