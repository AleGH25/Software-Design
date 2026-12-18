package org.example;

import org.example.CineVaultDomain.*;
import java.util.*;

public class Main {
    public static void main(String[] args) {
        ScreeningRepository repo = new ScreeningRepository();
        PricingService pricing = new PricingService();
        EventDispatcher dispatcher = new EventDispatcher();
        Map<String, Integer> loyaltyPoints = new LinkedHashMap<>();

        // Suscriptors of Domain Events
        dispatcher.register(SeatReservedEvent.class, ev -> {
            int earned = (int) Math.round(ev.price().amount() * 10);
            int totalPts = loyaltyPoints.merge(ev.customerId(), earned, Integer::sum);
            System.out.printf("  [DOMAIN EVENT -> SeatReservedEvent] Customer '%s' earned +%d pts (Loyalty Aggregate: %d pts)%n",
                    ev.customerId(), earned, totalPts);
        });

        dispatcher.register(ScreeningSoldOutEvent.class, ev ->
                System.out.printf("  [DOMAIN EVENT -> ScreeningSoldOutEvent] Screening '%s' is now FULL!%n",
                        ev.screeningId()));

        // Factory crea la sesión con aforo de 5 asientos
        Screening initial = ScreeningFactory.create("SCR-1", "Dune: Part Two", 5, 10.00);
        repo.save(initial, 1);

        Scanner sc = new Scanner(System.in);
        System.out.println("           CINEVAULT         ");
        System.out.println("Screening 'SCR-1' created (Capacity: 5 seats, Base: 10.00 EUR)");

        while (true) {
            System.out.println("| 1. Reserve Seat                                               |");
            System.out.println("| 2. View Screening State, Tickets & Loyalty Points             |");
            System.out.println("| 3. Test Value Objects                                         |");
            System.out.println("| 4. Test Double-Booking Conflict                               |");
            System.out.println("| 0. Exit                                                       |");
            System.out.print("Select option > ");
            String op = sc.nextLine().trim();

            if (op.equals("0")) break;

            try {
                Screening s = repo.findById("SCR-1");

                switch (op) {
                    case "1" -> {
                        System.out.print("  > Customer ID (C1): ");
                        String cust = sc.nextLine();
                        System.out.print("  > Row (A): ");
                        String row = sc.nextLine();
                        System.out.print("  > Seat Number (1): ");
                        int num = Integer.parseInt(sc.nextLine().trim());
                        System.out.print("  > Loyalty Member? (y/n): ");
                        boolean isMember = sc.nextLine().trim().equalsIgnoreCase("y");

                        // 1. Value Object (Cap. 15)
                        Seat seatVo = new Seat(row, num);
                        System.out.println("  [VALUE OBJECT]   Created Seat(" + seatVo + ")");

                        // 2. Aggregate Root + Domain Service
                        int expectedVer = s.getVersion();
                        s.reserveSeat(cust, seatVo, pricing, isMember);
                        System.out.println("  [DOMAIN SERVICE] Price (Member discount=" + isMember + ")");
                        System.out.println("  [AGGREGATE ROOT] New local Entity 'Ticket' added (v" + expectedVer + " -> v" + (expectedVer + 1) + ")");

                        // 3. Persistencia + Domain Events Dispatch
                        repo.save(s, expectedVer);
                        dispatcher.dispatch(s.pullEvents());
                    }
                    case "2" -> printBuildingBlocksReport(s, loyaltyPoints);
                    case "3" -> demoValueObjects();
                    case "4" -> simulateConcurrency(repo, pricing);
                    default -> System.out.println("  [WARN] Invalid option.");
                }
            } catch (ConcurrentModificationException e) {
                System.out.println("\n  [CONCURRENCY CONFLICT] " + e.getMessage());
            } catch (Exception e) {
                System.out.println("\n  [ERROR] " + e.getMessage());
            }
        }
    }

    private static void printBuildingBlocksReport(Screening s, Map<String, Integer> loyaltyPoints) {
        System.out.printf("   1. AGGREGATE ROOT:%n");
        System.out.printf("      -> ID: '%s' | Movie: '%s' | Version: v%d | Sold: %d/%d%n",
                s.getId(), s.getMovieTitle(), s.getVersion(), s.getTicketsCopy().size(), s.getMaxCapacity());
        System.out.printf("   2. VALUE OBJECTS inside Aggregate:%n");
        System.out.printf("      -> BasePrice: %s | TotalRevenue: %s%n",
                s.getBasePrice(), s.getTotalRevenue());
        System.out.println("   3. INTERNAL ENTITIES inside Aggregate:");
        if (s.getTicketsCopy().isEmpty()) {
            System.out.println("      -> (None yet. Reserve a seat in Option 1)");
        } else {
            s.getTicketsCopy().forEach(t -> System.out.println("      -> " + t));
        }
        System.out.println("   4. SEPARATE AGGREGATE:");
        System.out.println("      -> LoyaltyAccounts (by CustomerId): " + (loyaltyPoints.isEmpty() ? "(Empty)" : loyaltyPoints));
        System.out.println("  ===============================================================");
    }

    private static void demoValueObjects() {
        System.out.println("\n  --- Value Objects ---");
        Seat s1 = new Seat("a", 1);
        Seat s2 = new Seat("A", 1);
        System.out.println("  * Equality by attributes (no ID): Seat('a',1).equals(Seat('A',1)) -> " + s1.equals(s2));

        Money m1 = new Money(10.0, "eur");
        Money m2 = m1.add(new Money(8.0, "EUR"));
        System.out.println("  * Immutability & Combinability: m1=" + m1 + " (unchanged), m1.add(8)=" + m2 + " (new instance)");
    }

    private static void simulateConcurrency(ScreeningRepository repo, PricingService pricing) {
        System.out.println("\n  --- Optimistic Concurrency ---");
        Screening current = repo.findById("SCR-1");
        int initialVer = current.getVersion();
        System.out.println("  1. User A and User B both load 'SCR-1' at version v" + initialVer + ".");

        if (current.getTicketsCopy().size() < current.getMaxCapacity()) {
            String autoSeat = "Z" + (current.getTicketsCopy().size() + 1);
            current.reserveSeat("USER-A", new Seat(autoSeat.substring(0, 1), Integer.parseInt(autoSeat.substring(1))), pricing, false);
            current.pullEvents();
            repo.save(current, initialVer);
            System.out.println("  2. User A saves reservation (" + autoSeat + ") -> DB increments to v" + current.getVersion() + ".");
        } else {
            repo.save(current, initialVer);
            System.out.println("  2. User A updates aggregate -> DB increments to v" + current.getVersion() + ".");
        }

        System.out.println("  3. User B tries to save using stale version v" + initialVer + "...");
        repo.save(current, initialVer);
    }
}