package com.workshopnet.server;

/**
 * Standalone Workshop-Net Network Manager (NETMAN) Server.
 * Runs independently of the DMS GUI application.
 *
 * This is the equivalent of the proprietary AxoNet NETMAN,
 * reimplemented from the Workshop-Net XMLMSG protocol specification.
 */
public class NetmanStandalone {

    public static void main(String[] args) throws Exception {
        int port = 8181;
        if (args.length > 0) {
            port = Integer.parseInt(args[0]);
        }

        System.out.println("╔══════════════════════════════════════════════════════╗");
        System.out.println("║   Workshop-Net Network Manager (NETMAN) v5.0        ║");
        System.out.println("║   Protocol: XMLMSG 1.4.0.0 / WorkshopOrder 1.4.1.0 ║");
        System.out.println("╚══════════════════════════════════════════════════════╝");
        System.out.println();

        NetworkManager netman = new NetworkManager(port);
        netman.start();

        System.out.println();
        System.out.println("Server running at: http://localhost:" + port);
        System.out.println("Endpoint:          http://localhost:" + port + "/WorkshopOrder.bb");
        System.out.println("Orders loaded:     " + netman.getDataStore().getOrderCount());
        System.out.println();
        System.out.println("Press Ctrl+C to stop.");

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("\nShutting down NETMAN...");
            netman.stop();
        }));

        // Keep running
        Thread.currentThread().join();
    }
}
