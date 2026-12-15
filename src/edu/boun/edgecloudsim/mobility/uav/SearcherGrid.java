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
 * Searchers in neighbouring cells have to reach each other (be within the searcher's communication
 * radius R) at ALL times, so that what one of them finds can be passed on to the next. The
 * four circles are mirror images of one another: with y pointing north, the top-left searcher
 * starts at the east-most point of its circle and flies it clockwise, the top-right one is its
 * mirror image about the vertical middle line (it starts at the west-most point of its circle
 * and flies counter-clockwise), and the two bottom ones mirror the top ones about the horizontal
 * middle line. The four are therefore always at the same angle of their circles and always
 * horizontally (top pair, bottom pair) or vertically (left pair, right pair) aligned with their
 * neighbour; the distance to it is 2 * (margin + the circle's distance to the border) and varies
 * from 2 * margin (nearest point of both circles) to 2 * (margin + 2 * r) (farthest points).
 * <p>
 * The circle is the biggest one that keeps that largest distance within R (with
 * {@link #LINK_SLACK} metres to spare for the whole-metre positions of {@code Location}): a UAV that
 * covers as much of its cell as it can without losing its neighbours. It is tangent to both borders
 * its cell shares with its neighbours, {@code searcher_border_margin} metres away from them, i.e.
 * <pre>r = (R - LINK_SLACK) / 4 - margin / 2</pre>
 * and its centre is {@code margin + r} away from both borders. All the searchers fly at the
 * speed of their hosts (every searcher must declare the same one), so a lap takes 2 * PI * r / speed.
 */
public final class SearcherGrid {
    /** Metres the farthest two neighbouring searchers are kept inside the communication radius, for the rounding of positions. */
    static final double LINK_SLACK = 2.0;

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
     * {@link SimSettings#getHostRole(int)}), the map bounds, searcher_grid_cells and
     * searcher_border_margin.
     *
     * @throws IllegalArgumentException if the settings cannot form a grid: not 4 cells, not exactly
     *         one searcher in each cell, searchers that differ in speed or communication radius, or a
     *         communication radius too small for the margin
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
        int communicationRadius = radii.get(0);
        double circleRadius = Math.min((communicationRadius - LINK_SLACK) / 4 - margin / 2, (cellSize - margin) / 2);
        if (circleRadius < 1)
            throw new IllegalArgumentException("a searcher communication radius of " + communicationRadius + " m leaves no circle to fly with a searcher_border_margin of "
                    + margin + " m (the circle's radius would be " + circleRadius + " m)");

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
