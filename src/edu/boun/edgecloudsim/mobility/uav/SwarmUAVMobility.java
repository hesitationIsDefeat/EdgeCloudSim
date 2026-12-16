/*
 * Title:        EdgeCloudSim - Swarm UAV mobility
 *
 * Description:  Moves the searcher UAVs on their circles ({@link SearcherGrid}) and the compute UAVs by
 *               their own policy (LOCAL_FORCE, {@link LocalForcePolicy}).
 *
 * Licence:      GPL - http://www.gnu.org/copyleft/gpl.html
 */

package edu.boun.edgecloudsim.mobility.uav;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.cloudbus.cloudsim.core.CloudSim;
import org.cloudbus.cloudsim.core.SimEvent;

import edu.boun.edgecloudsim.core.SimManager;
import edu.boun.edgecloudsim.core.SimSettings;
import edu.boun.edgecloudsim.edge_server.EdgeServerManager;
import edu.boun.edgecloudsim.edge_server.uav.UAV;
import edu.boun.edgecloudsim.mobility.MobilityModel;
import edu.boun.edgecloudsim.utils.Location;
import edu.boun.edgecloudsim.utils.SimLogger;
import edu.boun.edgecloudsim.utils.SimUtils;

import static edu.boun.edgecloudsim.utils.SimUtils.RNG;

/**
 * ONAT: UAV mobility of tutorial20+: one model for the whole swarm, which has two kinds of UAV that move
 * by their own rules and, on purpose, never see each other:
 * <ul>
 *   <li>the SEARCHER UAVs (hosts with {@code <role>SEARCHER</role>} in edge_devices.xml) fly the
 *   {@link #SEARCHER_GRID} pattern - the map is cut into {@code searcher_grid_cells} equal cells, one
 *   searcher flies a circle in each, as big as its cell allows, mirroring its neighbours, who it meets once
 *   a lap (see {@link SearcherGrid} for the geometry). They only look for events (added later on) and
 *   inform the other UAVs about them: they serve no user and host no service.</li>
 *   <li>the COMPUTE UAVs (every other host) move by the compute policy ({@link #LOCAL_FORCE}, or
 *   {@link #NO} to hold still): each one is drawn to the users it sees (within its service radius) and
 *   pushed away by the other COMPUTE UAVs it knows, see {@link LocalForcePolicy}. There is no controller
 *   (no cloud) to tell it where the others are, so it knows only those it can talk to - the compute UAVs
 *   within its communication radius ({@link #getKnownComputeUavs}) - and nothing about the searchers, which
 *   neither push it nor are pushed by it.</li>
 * </ul>
 * Every {@code uav_mobility_interval} seconds all the UAVs are moved together: the searchers to where
 * their circles put them at that time (positions are computed from the time, not accumulated from step to
 * step, so the circles do not drift) and every compute UAV one step, at most {@link UAV#getMaxMoveDistance()}
 * long, decided from where everyone was at the start of the tick (so that none acts on a neighbour that has
 * already moved). In between they stay where they are, so the interval has to be short next to a lap (see
 * {@link SearcherGrid#getLapTime()}) for the flight to look like a circle.
 * <p>
 * Missions: later in the scenario a searcher that senses an event will inform the compute UAVs that host the
 * service the event needs, and they will leave where they are for where the event is.
 * {@link #assignMission} is the way to send a compute UAV somewhere: until {@link #clearMission} it flies to
 * the target at its top speed and stays there, ignoring the users and the other UAVs (which still feel it).
 */
public class SwarmUAVMobility extends UAVMobilityModel {
    public static final String SEARCHER_GRID = "SEARCHER_GRID";
    /** Compute UAVs hold still. */
    public static final String NO = "NO";
    /** Compute UAVs follow the users they see and repel the compute UAVs they know. */
    public static final String LOCAL_FORCE = "LOCAL_FORCE";

    /** ONAT: every searcher policy name this model supports. */
    public static final List<String> SUPPORTED_SEARCHER_POLICIES = List.of(SEARCHER_GRID);
    /** ONAT: every compute policy name this model supports. */
    public static final List<String> SUPPORTED_COMPUTE_POLICIES = List.of(NO, LOCAL_FORCE);

    /** ONAT: true if the policy name is one this model can run for the searchers. */
    public static boolean isSupportedSearcherPolicy(String policyName) {
        return SUPPORTED_SEARCHER_POLICIES.contains(policyName);
    }

    /** ONAT: true if the policy name is one this model can run for the compute UAVs. */
    public static boolean isSupportedComputePolicy(String policyName) {
        return SUPPORTED_COMPUTE_POLICIES.contains(policyName);
    }

    /**
     * ONAT: what a compute UAV knows about the other compute UAVs: the ones it can talk to (see
     * {@link UAV#isInCommunicationRange}). Searchers are never among them, whatever their distance - and a
     * searcher knows no compute UAV this way.
     *
     * @param self the UAV that asks
     * @param uavs every UAV of the swarm, searchers included
     */
    public static List<UAV> getKnownComputeUavs(UAV self, List<UAV> uavs) {
        List<UAV> known = new ArrayList<UAV>();
        if (self.isSearcher())
            return known;
        for (UAV other : uavs) {
            if (other != self && !other.isSearcher() && self.isInCommunicationRange(other))
                known.add(other);
        }
        return known;
    }

    private final String searcherPolicy;
    private final String computePolicy;
    private SearcherGrid grid;
    private List<UAV> allUavs = new ArrayList<UAV>();
    private List<UAV> searchers = new ArrayList<UAV>();
    private List<UAV> computeUavs = new ArrayList<UAV>();
    // Compute UAV host id -> where it was sent, see assignMission
    private final Map<Integer, Location> missions = new HashMap<Integer, Location>();

    public SwarmUAVMobility(String searcherPolicy, String computePolicy) {
        super();
        if (!isSupportedSearcherPolicy(searcherPolicy))
            throw new IllegalArgumentException("unknown searcher UAV mobility policy '" + searcherPolicy
                    + "' (supported: " + SUPPORTED_SEARCHER_POLICIES + ")");
        if (!isSupportedComputePolicy(computePolicy))
            throw new IllegalArgumentException("unknown compute UAV mobility policy '" + computePolicy
                    + "' (supported: " + SUPPORTED_COMPUTE_POLICIES + ")");
        this.searcherPolicy = searcherPolicy;
        this.computePolicy = computePolicy;
    }

    @Override
    public void initialize(EdgeServerManager edgeServerManager) {
        this.edgeServerManager = edgeServerManager;
        this.grid = SearcherGrid.fromSettings();
        if (SimSettings.getInstance().getUavMobilityInterval() <= 0)
            throw new IllegalArgumentException("uav_mobility_interval must be positive, got "
                    + SimSettings.getInstance().getUavMobilityInterval());
    }

    // ONAT: the UAVs exist once the datacenters have started, i.e. when this entity does
    @Override
    public void startEntity() {
        allUavs = edgeServerManager.getDatacenterList().stream()
                .flatMap(datacenter -> datacenter.getHostList().stream())
                .map(host -> (UAV) host)
                .toList();
        searchers = allUavs.stream().filter(UAV::isSearcher).toList();
        computeUavs = allUavs.stream().filter(uav -> !uav.isSearcher()).toList();

        Set<Integer> searcherIds = new HashSet<Integer>();
        for (UAV searcher : searchers)
            searcherIds.add(searcher.getId());
        if (!searcherIds.equals(new HashSet<Integer>(grid.getSearcherHostIds())))
            throw new IllegalStateException("the searcher hosts of edge_devices.xml (" + grid.getSearcherHostIds()
                    + ") are not all UAVs of the edge servers (found " + searcherIds + ")");

        SimLogger.printLine(String.format("\nSearcher UAVs (%s): %d searchers fly circles of %.1f m radius (a lap takes %.1f s), "
                + "neighbours pass each other (%.1f m apart) once a lap, are within communication radius %.0f m of each other "
                + "for %.0f%% of it (%.1f s at a time) and up to %.1f m apart otherwise",
                searcherPolicy, searchers.size(), grid.getCircleRadius(), grid.getLapTime(),
                grid.getMinNeighbourDistance(), grid.getCommunicationRadius(),
                100 * grid.getContactFraction(), grid.getContactFraction() * grid.getLapTime(),
                grid.getMaxNeighbourDistance()));
        if (!computeUavs.isEmpty()) {
            UAV first = computeUavs.get(0);
            SimLogger.printLine(String.format("Compute UAVs (%s): %d compute UAVs, each knows only the compute UAVs within its "
                    + "communication radius (%d m) and ignores the searchers%s",
                    computePolicy, computeUavs.size(), first.getCommunicationRadius(),
                    LOCAL_FORCE.equals(computePolicy)
                            ? String.format(", follows the users within its service radius (%d m) and flies at most %.0f m per step; "
                                    + "two of them that see the same users settle %.0f m apart (local_force_repulsion_gain %.0f)",
                                    first.getServiceRadius(), first.getMaxMoveDistance(),
                                    LocalForcePolicy.getSettlingDistance(SimSettings.getInstance().getLocalForceRepulsionGain()),
                                    SimSettings.getInstance().getLocalForceRepulsionGain())
                            : " and holds still"));
        }

        moveSearchers(0.0);
        scheduleNextMove();
    }

    @Override
    protected void processMoveEvent(SimEvent event) {
        double now = CloudSim.clock();
        moveSearchers(now);
        moveComputeUavs(now);
        scheduleNextMove();
    }

    // ---- missions ----

    /**
     * ONAT: sends a compute UAV to a place: from the next move on it flies there at its top speed, stays
     * there and no longer follows the users or feels the other UAVs, until {@link #clearMission}. A searcher
     * cannot be sent anywhere - it keeps flying its circle.
     *
     * @throws IllegalArgumentException if the UAV is a searcher
     */
    public void assignMission(UAV uav, Location target) {
        if (uav.isSearcher())
            throw new IllegalArgumentException("UAV" + uav.getId() + " is a searcher: it cannot be sent anywhere");
        missions.put(uav.getId(), target);
    }

    /** ONAT: ends the mission of a compute UAV: it goes back to its compute policy from where it is. */
    public void clearMission(UAV uav) {
        missions.remove(uav.getId());
    }

    /** @return true if the UAV has a mission */
    public boolean hasMission(UAV uav) {
        return missions.containsKey(uav.getId());
    }

    // ---- searchers ----

    private void moveSearchers(double time) {
        for (UAV searcher : searchers) {
            int[] position = grid.getPosition(searcher.getId(), time);
            place(searcher, position[0], position[1]);
        }
    }

    // ---- compute UAVs ----

    private void moveComputeUavs(double now) {
        boolean localForce = LOCAL_FORCE.equals(computePolicy);
        if (computeUavs.isEmpty() || (!localForce && missions.isEmpty()))
            return;

        // The users are the same for every UAV: look them up once. Each UAV then only sees those within its own service radius.
        List<Location> users = localForce ? getActiveUserLocations(now) : new ArrayList<Location>();

        // Everyone decides from where everyone is now, then everyone moves
        int[][] next = new int[computeUavs.size()][];
        for (int i = 0; i < computeUavs.size(); i++)
            next[i] = decideNextPosition(computeUavs.get(i), users, localForce);
        for (int i = 0; i < computeUavs.size(); i++) {
            if (next[i] != null)
                place(computeUavs.get(i), next[i][0], next[i][1]);
        }
    }

    private List<Location> getActiveUserLocations(double now) {
        MobilityModel mobilityModel = SimManager.getInstance().getMobilityModel();
        List<Location> users = new ArrayList<Location>();
        for (int deviceId = 0; deviceId < SimManager.getInstance().getNumOfMobileDevice(); deviceId++) {
            // Devices that have not entered the scenario yet do not count
            if (mobilityModel.isActive(deviceId, now))
                users.add(mobilityModel.getLocation(deviceId, now));
        }
        return users;
    }

    /** @return {x, y} the UAV moves to, or null if it stays where it is */
    private int[] decideNextPosition(UAV uav, List<Location> users, boolean localForce) {
        Location here = uav.getLocation();
        double dx;
        double dy;

        Location mission = missions.get(uav.getId());
        if (mission != null) {
            dx = mission.getXPos() - here.getXPos();
            dy = mission.getYPos() - here.getYPos();
        } else if (localForce) {
            List<Location> seen = new ArrayList<Location>();
            for (Location user : users) {
                if (SimUtils.getEuclideanDistance(here, user) <= uav.getServiceRadius())
                    seen.add(user);
            }
            List<Location> known = new ArrayList<Location>();
            for (UAV other : getKnownComputeUavs(uav, allUavs))
                known.add(other.getLocation());

            double[] wanted = LocalForcePolicy.desiredDisplacement(here, seen, known,
                    SimSettings.getInstance().getLocalForceRepulsionGain());
            dx = wanted[0];
            dy = wanted[1];
            if (dx == 0 && dy == 0 && seen.isEmpty()) {
                // nothing to follow or to avoid: wander along one axis, as LOCAL_FORCE does
                int step = (RNG.nextInt((int) uav.getMaxMoveDistance()) + 1) * (RNG.nextBoolean() ? 1 : -1);
                if (RNG.nextBoolean())
                    dx = step;
                else
                    dy = step;
            }
        } else {
            return null;
        }

        // At most what the UAV can fly in one step
        double length = Math.sqrt(dx * dx + dy * dy);
        double ratio = length > uav.getMaxMoveDistance() ? uav.getMaxMoveDistance() / length : 1.0;
        return new int[] {(int) Math.round(here.getXPos() + dx * ratio), (int) Math.round(here.getYPos() + dy * ratio)};
    }

    // ---- shared ----

    /** Puts the UAV at (x, y), kept inside the map. */
    private void place(UAV uav, int x, int y) {
        SimSettings settings = SimSettings.getInstance();
        int newX = (int) Math.max(settings.getWesternBound(), Math.min(settings.getEasternBound(), x));
        int newY = (int) Math.max(settings.getSouthernBound(), Math.min(settings.getNorthernBound(), y));
        Location current = uav.getLocation();
        uav.setPlace(new Location(current.getPlaceTypeIndex(), current.getServingWlanId(), newX, newY));
    }

    private void scheduleNextMove() {
        schedule(getId(), SimSettings.getInstance().getUavMobilityInterval(), SimSettings.EDGE_SERVER_MOVE);
    }
}
