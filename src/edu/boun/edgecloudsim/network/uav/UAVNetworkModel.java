package edu.boun.edgecloudsim.network.uav;

import edu.boun.edgecloudsim.core.SimManager;
import edu.boun.edgecloudsim.core.SimSettings;
import edu.boun.edgecloudsim.edge_client.Task;
import edu.boun.edgecloudsim.edge_server.uav.UAV;
import edu.boun.edgecloudsim.network.NetworkModel;
import edu.boun.edgecloudsim.utils.Location;
import edu.boun.edgecloudsim.utils.SimUtils;
import org.cloudbus.cloudsim.Datacenter;
import org.cloudbus.cloudsim.Host;
import org.cloudbus.cloudsim.core.CloudSim;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/**
 * ONAT: WLAN model between mobile devices and UAVs, driven entirely by what actually
 * happens in the simulation instead of configured averages:
 * <ul>
 *   <li>Payload: an upload carries the task's own input size and a download its own output
 *   size (what the task was really generated with), not the application's mean sizes.</li>
 *   <li>Bandwidth: derived from the device's and the UAV's positions at the moment of the
 *   transfer (see {@link #getBandwidthAtDistance(double, int, int)}).</li>
 *   <li>Contention: every UAV has ONE radio, a first-come-first-served link shared by all its
 *   traffic - the users' and the other UAVs' (see {@link #getUavRelayDelay}). A transfer
 *   waits behind the transfers that were actually started on that radio and are still in
 *   progress, so the queueing delay follows the real arrival times and sizes instead of
 *   an M/M/1 estimate built from the mean inter-arrival time and the number of devices
 *   standing nearby.</li>
 *   <li>Congestion (default_config.properties' network_congestion=LOSS_PENALTY): the busier a
 *   radio, the more packets are lost, and every lost packet is sent again, so the same payload
 *   takes longer to get through. See {@link #lossProbability(double)}.</li>
 * </ul>
 * A transfer that cannot take place (no UAV link, or the device is outside the UAV's service
 * radius) returns 0.0, which the callers treat as a rejection.
 */
public class UAVNetworkModel extends NetworkModel {
    private static final int MAX_WLAN_BANDWIDTH = SimSettings.getInstance().getWlanBandwidth();

    // Sizes are whole KB (the sampled sizes are truncated to long), so a sub-KB payload shows
    // up as 0 - treat it as the smallest representable payload, since a 0 s delay would be
    // read by the callers as a rejected transfer.
    private static final long MIN_PAYLOAD_KB = 1;

    // Simulation time at which each UAV's radio (keyed by host id) finishes the transfers
    // started so far, i.e. when a transfer arriving now could actually start.
    private final Map<Integer, Double> linkFreeAt = new HashMap<Integer, Double>();

    // Every transfer booked on a UAV's radio as {start, end}, oldest first (the transfers of one
    // radio never overlap) - only kept when congestion is on, it is what the load is measured from.
    private final Map<Integer, Deque<double[]>> bookedTransfers = new HashMap<Integer, Deque<double[]>>();

    /**
     * Constructs a new NetworkModel instance with the specified parameters.
     *
     * @param _numberOfMobileDevices the total number of mobile devices in the simulation
     * @param _simScenario           the simulation scenario identifier used for configuration
     */
    public UAVNetworkModel(int _numberOfMobileDevices, String _simScenario) {
        super(_numberOfMobileDevices, _simScenario);
    }

    @Override
    public void initialize() {
        linkFreeAt.clear();
        bookedTransfers.clear();
    }

    /** The bandwidth (Kbps) of a link of the given maximum at the given distance - the same fall-off for both link types. */
    private int getBandwidthAtDistance(double distance, int maxBandwidth, int range) {
        if (distance > range) {
            return 0; // Out of range cutoff
        }
        
        double referenceDistance = 25.0; // Near-field boundary
        if (distance <= referenceDistance) {
            return maxBandwidth;
        }

        // 1. Calculate SNR based on 1/d^2 (Free Space Path Loss)
        // Assume a strong baseline linear SNR of 1000 (~30 dB) at 25 meters
        double baseSnr = 1000.0; 
        double currentSnr = baseSnr * Math.pow(referenceDistance / distance, 2);
        
        // 2. Calculate Bandwidth capacity using Shannon-Hartley: C = B * log2(1 + SNR)
        // We use Math.log() divided by Math.log(2) to get base-2 logarithm
        double maxCapacity = Math.log(1 + baseSnr) / Math.log(2);
        double currentCapacity = Math.log(1 + currentSnr) / Math.log(2);
        
        // 3. Find the ratio and apply it to the max bandwidth
        double capacityRatio = currentCapacity / maxCapacity;
        
        return (int) (maxBandwidth * capacityRatio);
    }

    /**
     * Finds the UAV physically closest to the given location that serves users (a searcher UAV
     * does not), regardless of its service radius or current load. Used as a stand-in for "the UAV
     * this device's radio would associate with" when the orchestrator hasn't chosen a target VM yet
     * (see getUploadDelay) - association is driven by proximity, not by the
     * orchestrator's load-balancing decision, so this is independent of (and doesn't
     * duplicate) EdgeOrchestrator VM-selection policies.
     */
    private UAV findNearestUAV(Location location) {
        UAV nearest = null;
        double minDistance = Double.MAX_VALUE;
        for (Datacenter dc : SimManager.getInstance().getEdgeServerManager().getDatacenterList()) {
            for (Host h : dc.getHostList()) {
                if (h instanceof UAV uav && !uav.isSearcher()) {
                    double distance = SimUtils.getEuclideanDistance(location, uav.getLocation());
                    if (distance < minDistance) {
                        minDistance = distance;
                        nearest = uav;
                    }
                }
            }
        }
        return nearest;
    }

    /**
     * Where the device is right now (not where the task was submitted): a download happens
     * after the device has moved on, and the UAVs move too, so the distance has to be taken
     * from the positions at the moment of the transfer.
     */
    private Location getCurrentDeviceLocation(Task task) {
        return SimManager.getInstance().getMobilityModel().getLocation(task.getMobileDeviceId(), CloudSim.clock());
    }

    /**
     * Computes how long moving payloadKB between the device and the given UAV takes right
     * now and books that time on the UAV's shared link, so the transfers that follow queue
     * behind it. The callers (DefaultMobileDeviceManager) ask for the delay once per real
     * transfer and start the transfer whenever the result is positive, so booking it here is
     * equivalent to starting the transfer.
     *
     * @return the delay in seconds (waiting for the link plus transmission), or 0.0 if
     *         there is no UAV link to carry it or the device is out of the UAV's range
     */
    private double getTransferDelay(UAV uav, Location deviceLocation, long payloadKB) {
        if (uav == null)
            return 0.0;

        int bandwidth /*Kbps*/ = getBandwidthAtDistance(SimUtils.getEuclideanDistance(deviceLocation, uav.getLocation()),
                MAX_WLAN_BANDWIDTH, uav.getServiceRadius());
        if (bandwidth <= 0)
            return 0.0;

        return bookTransfer(payloadKB, bandwidth, uav.getId());
    }

    /**
     * Books a transfer on the radios of the given UAVs (one for a user transfer, both ends for a
     * UAV-to-UAV one): it starts once every one of them is free, takes the transmission time of the
     * payload stretched by the retransmissions the radios' current load causes, and keeps all of
     * them busy until it ends.
     *
     * @return the delay in seconds from now until the transfer has ended
     */
    private double bookTransfer(long payloadKB, int bandwidthKbps, int... hostIds) {
        double now = CloudSim.clock();
        double transferStart = now;
        double load = 0.0;
        for (int hostId : hostIds) {
            transferStart = Math.max(transferStart, linkFreeAt.getOrDefault(hostId, 0.0));
            load = Math.max(load, getLinkLoad(hostId));
        }

        double transmissionTime = Math.max(payloadKB, MIN_PAYLOAD_KB) * 8.0 / bandwidthKbps; // KB -> Kb, Kb / Kbps = s
        // Every lost packet is sent again, so with a loss probability p the payload takes 1 / (1 - p) times as long
        double transferEnd = transferStart + transmissionTime / (1.0 - lossProbability(load));

        for (int hostId : hostIds) {
            linkFreeAt.put(hostId, transferEnd);
            if (SimSettings.getInstance().getNetworkCongestion())
                bookedTransfers.computeIfAbsent(hostId, id -> new ArrayDeque<double[]>()).addLast(new double[] { transferStart, transferEnd });
        }

        return transferEnd - now;
    }

    /**
     * How busy a UAV's radio is, in [0, 1]: the share of the time from link_load_window seconds ago
     * to link_load_window seconds ahead that transfers were (or are already booked to be) on the
     * air. Looking ahead as well means a radio with a long queue counts as busy before it has
     * spent a whole window sending. 0 when congestion is off.
     */
    public double getLinkLoad(int hostId) {
        SimSettings settings = SimSettings.getInstance();
        Deque<double[]> transfers = bookedTransfers.get(hostId);
        if (!settings.getNetworkCongestion() || transfers == null)
            return 0.0;

        double window = settings.getLinkLoadWindow();
        double from = CloudSim.clock() - window;
        double to = CloudSim.clock() + window;
        while (!transfers.isEmpty() && transfers.peekFirst()[1] < from)
            transfers.removeFirst();

        double busy = 0.0;
        for (double[] transfer : transfers) {
            busy += Math.max(0.0, Math.min(transfer[1], to) - Math.max(transfer[0], from));
        }
        return Math.min(1.0, busy / (2.0 * window));
    }

    /**
     * The probability that a packet is lost on a radio of the given load: link_loss_max *
     * load ^ link_loss_exponent, i.e. nothing is lost on an idle radio and link_loss_max on one
     * that is always busy. The one place to replace with a real packet loss model; 0 when
     * congestion is off.
     */
    protected double lossProbability(double load) {
        SimSettings settings = SimSettings.getInstance();
        if (!settings.getNetworkCongestion())
            return 0.0;
        return settings.getLinkLossMax() * Math.pow(load, settings.getLinkLossExponent());
    }

    /**
     * The delay to move a payload from one UAV to another over their radios: the two must be within
     * the longer communication radius of the two (otherwise {@link #NO_LINK}), the bandwidth falls with their distance
     * from uav_bandwidth like a user's does from wlan_bandwidth, and the transfer queues behind
     * whatever else both radios are sending - users' payloads included - and is slowed by their load.
     */
    @Override
    public double getUavRelayDelay(int sourceHostId, int destHostId, double dataSizeKB) {
        Host source = SimUtils.getHostFromId(sourceHostId);
        Host dest = SimUtils.getHostFromId(destHostId);
        if (!(source instanceof UAV) || !(dest instanceof UAV))
            return NO_LINK;
        if (sourceHostId == destHostId)
            return 0.0;

        // ONAT: the link is as long as the longer communication radius of its two ends - a UAV that
        // reaches far (a searcher) can talk to one that reaches less (a worker) when it is within its range
        int linkRadius = Math.max(((UAV) source).getCommunicationRadius(), ((UAV) dest).getCommunicationRadius());
        double distance = SimUtils.getEuclideanDistance(((UAV) source).getLocation(), ((UAV) dest).getLocation());
        if (distance > linkRadius)
            return NO_LINK;

        int maxBandwidth = SimSettings.getInstance().getUavBandwidth();
        if (maxBandwidth <= 0)
            return 0.0; // the inter-UAV link is disabled, as for the layers of a DAG

        int bandwidth /*Kbps*/ = getBandwidthAtDistance(distance, maxBandwidth, linkRadius);
        if (bandwidth <= 0)
            return NO_LINK;

        return bookTransfer((long) Math.ceil(dataSizeKB), bandwidth, sourceHostId, destHostId);
    }

    @Override
    public double getUploadDelay(int sourceDeviceId, int destDeviceId, Task task) {
        Location deviceLocation = getCurrentDeviceLocation(task);

        Host destHost = SimUtils.getHostFromId(destDeviceId);
        UAV uav = null;
        if (destHost instanceof UAV) {
            // Caller already knows the bound host (e.g. a partitioned task's
            // pre-selected sibling VM) - use it directly.
            uav = (UAV) destHost;
        } else if (destDeviceId == SimSettings.GENERIC_EDGE_DEVICE_ID) {
            // Upload delay for a not-yet-partitioned task is computed before the
            // orchestrator binds a VM, so destDeviceId is just the generic-edge
            // sentinel here, not a real host ID. Approximate with the nearest UAV,
            // since WLAN association is driven by radio proximity, not by the
            // orchestrator's (possibly load-based) VM placement decision.
            uav = findNearestUAV(deviceLocation);
        }

        return getTransferDelay(uav, deviceLocation, task.getCloudletFileSize());
    }

    @Override
    public double getDownloadDelay(int sourceDeviceId, int destDeviceId, Task task) {
        // Unlike getUploadDelay, the first parameter is the already-bound host (the UAV
        // sending the result back) and the second is the mobile device receiving it.
        Host sourceHost = SimUtils.getHostFromId(sourceDeviceId);
        UAV uav = (sourceHost instanceof UAV) ? (UAV) sourceHost : null;

        return getTransferDelay(uav, getCurrentDeviceLocation(task), task.getCloudletOutputSize());
    }

    @Override
    public void uploadStarted(Location accessPointLocation, int destDeviceId) {

    }

    @Override
    public void uploadFinished(Location accessPointLocation, int destDeviceId) {

    }

    @Override
    public void downloadStarted(Location accessPointLocation, int sourceDeviceId) {

    }

    @Override
    public void downloadFinished(Location accessPointLocation, int sourceDeviceId) {

    }
}
