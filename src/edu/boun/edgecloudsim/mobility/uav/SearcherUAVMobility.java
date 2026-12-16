/*
 * Title:        EdgeCloudSim - Searcher UAV mobility
 *
 * Description:  Flies the searcher UAVs of the swarm on their circles, see {@link SearcherGrid}.
 *
 * Licence:      GPL - http://www.gnu.org/copyleft/gpl.html
 */

package edu.boun.edgecloudsim.mobility.uav;

import java.util.ArrayList;
import java.util.List;

import org.cloudbus.cloudsim.Host;
import org.cloudbus.cloudsim.core.CloudSim;
import org.cloudbus.cloudsim.core.SimEvent;

import edu.boun.edgecloudsim.core.SimSettings;
import edu.boun.edgecloudsim.edge_server.EdgeServerManager;
import edu.boun.edgecloudsim.edge_server.uav.UAV;
import edu.boun.edgecloudsim.utils.Location;
import edu.boun.edgecloudsim.utils.SimLogger;

/**
 * ONAT: UAV mobility of tutorial20+: the swarm's SEARCHER UAVs (hosts with
 * {@code <role>SEARCHER</role>} in edge_devices.xml) fly the {@link #SEARCHER_GRID} pattern - the
 * map is cut into {@code searcher_grid_cells} equal cells, one searcher flies a circle in each,
 * as big as its cell allows, and the circles are mirror images of one another, so that every searcher
 * meets its neighbours once a lap - they talk while they are close, then move apart to cover their
 * cells (see {@link SearcherGrid} for the geometry). They only look for events (added later on)
 * and inform the other UAVs about them: they serve no user and host no service.
 * <p>
 * Every {@code uav_mobility_interval} seconds all the searchers are moved together to where
 * their circles put them at that time (positions are computed from the time, not accumulated
 * from step to step, so the circles do not drift); in between they stay where they are, so the
 * interval has to be short next to a lap (see {@link SearcherGrid#getLapTime()}) for the flight to
 * look like a circle. Every other UAV (the workers) stays where it starts: they get their own
 * mobility policy later.
 */
public class SearcherUAVMobility extends UAVMobilityModel {
    public static final String SEARCHER_GRID = "SEARCHER_GRID";

    /** ONAT: every policy name this model supports. */
    public static final List<String> SUPPORTED_POLICIES = List.of(SEARCHER_GRID);

    /** ONAT: true if the policy name is one this model can run. */
    public static boolean isSupportedPolicy(String policyName) {
        return SUPPORTED_POLICIES.contains(policyName);
    }

    private final String policyName;
    private SearcherGrid grid;
    private List<UAV> searchers = new ArrayList<UAV>();

    public SearcherUAVMobility(String policyName) {
        super();
        if (!isSupportedPolicy(policyName))
            throw new IllegalArgumentException("unknown searcher UAV mobility policy '" + policyName
                    + "' (supported: " + SUPPORTED_POLICIES + ")");
        this.policyName = policyName;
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
        searchers = new ArrayList<UAV>();
        for (int hostId : grid.getSearcherHostIds()) {
            for (var datacenter : edgeServerManager.getDatacenterList()) {
                for (Host host : datacenter.getHostList()) {
                    if (host.getId() == hostId) searchers.add((UAV) host);
                }
            }
        }
        if (searchers.size() != grid.getSearcherHostIds().size())
            throw new IllegalStateException("the searcher hosts of edge_devices.xml (" + grid.getSearcherHostIds()
                    + ") are not all UAVs of the edge servers (found " + searchers.size() + ")");

        SimLogger.printLine(String.format("\nSearcher UAVs (%s): %d searchers fly circles of %.1f m radius (a lap takes %.1f s), "
                + "neighbours pass each other (%.1f m apart) once a lap, are within communication radius %.0f m of each other "
                + "for %.0f%% of it (%.1f s at a time) and up to %.1f m apart otherwise",
                policyName, searchers.size(), grid.getCircleRadius(), grid.getLapTime(),
                grid.getMinNeighbourDistance(), grid.getCommunicationRadius(),
                100 * grid.getContactFraction(), grid.getContactFraction() * grid.getLapTime(),
                grid.getMaxNeighbourDistance()));

        moveSearchers(0.0);
        scheduleNextMove();
    }

    @Override
    protected void processMoveEvent(SimEvent event) {
        moveSearchers(CloudSim.clock());
        scheduleNextMove();
    }

    private void moveSearchers(double time) {
        for (UAV searcher : searchers) {
            int[] position = grid.getPosition(searcher.getId(), time);
            Location current = searcher.getLocation();
            searcher.setPlace(new Location(current.getPlaceTypeIndex(), current.getServingWlanId(), position[0], position[1]));
        }
    }

    private void scheduleNextMove() {
        schedule(getId(), SimSettings.getInstance().getUavMobilityInterval(), SimSettings.EDGE_SERVER_MOVE);
    }
}
