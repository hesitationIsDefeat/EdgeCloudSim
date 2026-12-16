/*
 * Title:        EdgeCloudSim - Searcher UAV grid
 *
 * Description:  The geometry of the circles the searcher UAVs fly, see {@link SearcherUAVMobility}.
 *
 * Licence:      GPL - http://www.gnu.org/copyleft/gpl.html
 */

package edu.boun.edgecloudsim.mobility.uav;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import edu.boun.edgecloudsim.core.SimSettings;
import edu.boun.edgecloudsim.edge_server.uav.UAV;

/**
 * ONAT: Where every searcher UAV is at any time. The map (the area between the
 * {@code *_bound} values of default_config.properties) is cut into {@code searcher_grid_cells}
 * equal cells, one searcher UAV per cell (the searcher whose datacenter in edge_devices.xml lies
 * in that cell), and each flies a circle for the whole run. Only 4 cells (2x2, the quadrants) are
 * supported so far.
 * <p>
 * The four circles are mirror images of one another: with y pointing north, the top-left searcher
 * starts at the east-most point of its circle and flies it clockwise, the top-right one is its
 * mirror image about the vertical middle line (it starts at the west-most point of its circle
 * and flies counter-clockwise), and the two bottom ones mirror the top ones about the horizontal
 * middle line. The four are therefore always at the same angle of their circles and always
 * horizontally (top pair, bottom pair) or vertically (left pair, right pair) aligned with their
 * neighbour. The distance to a neighbour is 2 * (margin + r * (1 - cos(angle))) - it swings from
 * 2 * margin, where the two pass each other next to the border they share (top pair and bottom pair
 * at the start, left pair and right pair a quarter of a lap later), to 2 * (margin + 2 * r) half a
 * lap after.
 * <p>
 * Neighbours need NOT stay in reach of each other: they talk while they are close (within the
 * searchers' communication radius R, see {@link #getContactFraction()}), then move apart to cover
 * their own cells, and meet again a lap later - so the size of a circle comes from the cell alone and
 * is independent of the other searchers and of R. It is the biggest circle that fits the cell, i.e.
 * concentric with it and {@code searcher_border_margin} metres from all four of its borders,
 * <pre>r = cell size / 2 - margin</pre>
 * or the one {@code searcher_circle_radius} asks for (at most that big), tangent to the two borders
 * the cell shares with its neighbours. Either way the centre is {@code margin + r} away from those
 * borders. All the searchers fly at the speed of their hosts (every searcher must declare the same
 * one), so a lap takes 2 * PI * r / speed.
 */
public final class SearcherGrid {
    /** The cells, row by row from the top (north) left: index = 2 * row + column. */
    private static final String[] CELL_NAMES = {"top-left", "top-right", "bottom-left", "bottom-right"};

    private final double midX;
    private final double midY;
    private final double margin;
    private final double circleRadius;
    private final double communicationRadius;
    private final double speed;
    // Searcher host id -> the cell it flies in, in host id order
    private final Map<Integer, Integer> cellOfHost;

    private SearcherGrid(double midX, double midY, double margin, double circleRadius, double communicationRadius,
            double speed, Map<Integer, Integer> cellOfHost) {
        this.midX = midX;
        this.midY = midY;
        this.margin = margin;
        this.circleRadius = circleRadius;
        this.communicationRadius = communicationRadius;
        this.speed = speed;
        this.cellOfHost = cellOfHost;
    }

    /**
     * Builds the grid from the settings: the searcher hosts of edge_devices.xml (see
     * {@link SimSettings#getHostRole(int)}), the map bounds, searcher_grid_cells,
     * searcher_border_margin and searcher_circle_radius.
     *
     * @throws IllegalArgumentException if the settings cannot form a grid: not 4 cells, not exactly
     *         one searcher in each cell, searchers that differ in speed or communication radius, or
     *         a margin or circle radius that leaves no circle that fits a cell
     */
    public static SearcherGrid fromSettings() {
        SimSettings settings = SimSettings.getInstance();
        if (settings.getSearcherGridCells() != 4)
            throw new IllegalArgumentException("searcher_grid_cells is " + settings.getSearcherGridCells()
                    + " but only a 4-cell grid is supported so far");

        double west = settings.getWesternBound();
        double east = settings.getEasternBound();
        double south = settings.getSouthernBound();
        double north = settings.getNorthernBound();
        if (east <= west || north <= south)
            throw new IllegalArgumentException("the map bounds of default_config.properties do not enclose an area");
        double midX = (west + east) / 2;
        double midY = (south + north) / 2;

        // Host ids are assigned in datacenter-then-host document order, see SimSettings.getHostRole()
        Map<Integer, Integer> cellOfHost = new LinkedHashMap<Integer, Integer>();
        String[] cellOwner = new String[CELL_NAMES.length];
        List<Integer> speeds = new ArrayList<Integer>();
        List<Integer> radii = new ArrayList<Integer>();
        int hostId = 0;
        NodeList datacenters = settings.getEdgeDevicesDocument().getElementsByTagName("datacenter");
        for (int i = 0; i < datacenters.getLength(); i++) {
            Element datacenter = (Element) datacenters.item(i);
            Element location = (Element) datacenter.getElementsByTagName("location").item(0);
            double x = Double.parseDouble(location.getElementsByTagName("x_pos").item(0).getTextContent().trim());
            double y = Double.parseDouble(location.getElementsByTagName("y_pos").item(0).getTextContent().trim());
            int cell = (y >= midY ? 0 : 2) + (x >= midX ? 1 : 0);

            int hostsOfDatacenter = datacenter.getElementsByTagName("host").getLength();
            for (int j = 0; j < hostsOfDatacenter; j++, hostId++) {
                if (!SimSettings.UAV_ROLE_SEARCHER.equals(settings.getHostRole(hostId)))
                    continue;
                if (cellOwner[cell] != null)
                    throw new IllegalArgumentException("two searchers (hosts " + cellOwner[cell] + " and " + hostId
                            + " of edge_devices.xml) start in the " + CELL_NAMES[cell] + " cell, but there must be one per cell");
                cellOwner[cell] = Integer.toString(hostId);
                cellOfHost.put(hostId, cell);
                speeds.add(settings.getHostSpeed(hostId) > 0 ? settings.getHostSpeed(hostId) : UAV.DEFAULT_SPEED);
                // as UAV does: no <communication_radius> means the service radius, and no <service_radius> the default
                int serviceRadius = settings.getHostServiceRadius(hostId) > 0 ? settings.getHostServiceRadius(hostId) : UAV.SERVICE_RADIUS;
                radii.add(settings.getHostCommunicationRadius(hostId) > 0 ? settings.getHostCommunicationRadius(hostId) : serviceRadius);
            }
        }

        for (int cell = 0; cell < CELL_NAMES.length; cell++) {
            if (cellOwner[cell] == null)
                throw new IllegalArgumentException("no searcher (a host with <role>SEARCHER</role> in edge_devices.xml) starts in the "
                        + CELL_NAMES[cell] + " cell, but there must be one per cell");
        }
        if (speeds.stream().distinct().count() > 1 || radii.stream().distinct().count() > 1)
            throw new IllegalArgumentException("the searchers must all have the same <speed> and <communication_radius> "
                    + "(they fly mirror images of one circle), got speeds " + speeds + " and communication radii " + radii);

        double cellSize = Math.min((east - west) / 2, (north - south) / 2);
        double margin = settings.getSearcherBorderMargin();
        if (margin <= 0)
            throw new IllegalArgumentException("searcher_border_margin must be above 0: neighbours pass each other twice that far apart");
        int communicationRadius = radii.get(0);
        if (2 * margin > communicationRadius)
            throw new IllegalArgumentException("a searcher_border_margin of " + margin + " m keeps neighbours " + 2 * margin
                    + " m apart at their closest, farther than their communication radius of " + communicationRadius
                    + " m: they would never be able to talk to each other");
        // The circle of a searcher only has to fit its own cell: concentric with it, margin m from every border
        double biggestRadius = cellSize / 2 - margin;
        double requestedRadius = settings.getSearcherCircleRadius();
        double circleRadius = requestedRadius > 0 ? requestedRadius : biggestRadius;
        if (biggestRadius < 1)
            throw new IllegalArgumentException("a searcher_border_margin of " + margin + " m leaves no circle to fly in a cell of "
                    + cellSize + " m");
        if (circleRadius < 1 || circleRadius > biggestRadius)
            throw new IllegalArgumentException("a searcher_circle_radius of " + requestedRadius + " m does not fit a cell of " + cellSize
                    + " m with a searcher_border_margin of " + margin + " m (at most " + biggestRadius + " m)");

        return new SearcherGrid(midX, midY, margin, circleRadius, communicationRadius, speeds.get(0), cellOfHost);
    }

    /** @return the host ids of the searchers, in ascending order */
    public List<Integer> getSearcherHostIds() {
        return new ArrayList<Integer>(cellOfHost.keySet());
    }

    /** @return the radius (m) of the circle every searcher flies */
    public double getCircleRadius() {
        return circleRadius;
    }

    /** @return the time (s) a searcher needs for one lap */
    public double getLapTime() {
        return 2 * Math.PI * circleRadius / speed;
    }

    /** @return the communication radius (m) of the searchers */
    public double getCommunicationRadius() {
        return communicationRadius;
    }

    /** @return the largest distance (m) two neighbouring searchers ever have */
    public double getMaxNeighbourDistance() {
        return 2 * (margin + 2 * circleRadius);
    }

    /** @return the smallest distance (m) two neighbouring searchers ever have: where they pass each other */
    public double getMinNeighbourDistance() {
        return 2 * margin;
    }

    /**
     * @return the share (0..1) of a lap two neighbouring searchers are within the communication radius
     *         of each other - once a lap, around the moment they pass each other. Their distance is
     *         2 * (margin + r * (1 - cos(angle))), which is within R for angles up to
     *         acos(1 - (R / 2 - margin) / r).
     */
    public double getContactFraction() {
        double x = (communicationRadius / 2 - margin) / circleRadius;
        if (x <= 0)
            return 0.0;
        if (x >= 2)
            return 1.0;
        return Math.acos(1 - x) / Math.PI;
    }

    /** @return the name of the cell the searcher with this host id flies in, e.g. "top-left" */
    public String getCellName(int hostId) {
        return CELL_NAMES[cellOfHost.get(hostId)];
    }

    /**
     * @param hostId the host id of a searcher
     * @param time the simulation time (s); 0 is where the circle starts (east-most point for the
     *             left cells, west-most for the right ones)
     * @return {x, y} of the searcher, rounded to the whole metres a {@code Location} holds
     */
    public int[] getPosition(int hostId, double time) {
        int cell = cellOfHost.get(hostId);
        // The top-left searcher flies clockwise: the angle falls with time
        double angle = -speed / circleRadius * time;
        double offsetX = -(margin + circleRadius) + circleRadius * Math.cos(angle);
        double offsetY = (margin + circleRadius) + circleRadius * Math.sin(angle);
        // The other cells mirror it about the vertical (right cells) and horizontal (bottom cells) middle line
        double x = (cell % 2 == 0) ? midX + offsetX : midX - offsetX;
        double y = (cell / 2 == 0) ? midY + offsetY : midY - offsetY;
        return new int[] {(int) Math.round(x), (int) Math.round(y)};
    }
}
