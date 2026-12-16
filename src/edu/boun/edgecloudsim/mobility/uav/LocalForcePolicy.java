/*
 * Title:        EdgeCloudSim - LOCAL_FORCE rule of one UAV
 *
 * Description:  Where one UAV wants to go under the LOCAL_FORCE policy, see {@link SwarmUAVMobility}.
 *
 * Licence:      GPL - http://www.gnu.org/copyleft/gpl.html
 */

package edu.boun.edgecloudsim.mobility.uav;

import java.util.List;

import edu.boun.edgecloudsim.utils.Location;

import static edu.boun.edgecloudsim.utils.SimUtils.RNG;

/**
 * ONAT: The LOCAL_FORCE rule of {@link BasicUAVMobility} for ONE UAV, as a function of what that UAV
 * knows - nothing global, and nothing about the other kinds of UAVs unless the caller passes it in:
 * <ul>
 *   <li>attraction: the vector from the UAV to the centroid of the users it sees (the ones within
 *   its service radius), none when it sees no user;</li>
 *   <li>repulsion: every UAV it knows pushes it away along the line between them with an inverse-square
 *   strength, gain / distance^2 metres, so UAVs drawn to the same crowd settle apart.</li>
 * </ul>
 * The two are added; the caller caps the length of the move at what the UAV can fly in one tick and, when
 * nothing attracts or repels it, lets it wander (see {@link SwarmUAVMobility}).
 * <p>
 * How far apart two UAVs that see the same users settle is decided by the gain: the attraction is a spring
 * (its length is the distance to the centroid, whatever it is), the repulsion falls with the square of the
 * distance, so two UAVs d metres apart that share one centroid are in balance where d / 2 = gain / d^2, i.e.
 * d = (2 * gain)^(1/3) - 34 m for BasicUAVMobility's gain of 20000, which leaves UAVs that see the same
 * users almost on top of each other (tutorial20 uses 250000: 79 m). {@link #getSettlingDistance} gives it.
 * BasicUAVMobility's LOCAL_FORCE takes the other UAVs from a fixed coordination radius of twice the service
 * radius; here the UAV knows the ones it can talk to, whatever that is.
 */
final class LocalForcePolicy {
    /** UAVs closer than this (m) repel each other as if they were this far apart, so that two on the very same spot are still pushed apart. */
    static final double MIN_DISTANCE = 1.0;

    private LocalForcePolicy() {
    }

    /**
     * @param repulsionGain the repulsion strength, in metres at a distance of 1 m (BasicUAVMobility: 20000)
     * @return how far apart (m) two UAVs end up when they see the very same users and nothing else is around
     */
    static double getSettlingDistance(double repulsionGain) {
        return Math.cbrt(2 * repulsionGain);
    }

    /**
     * @param self the position of the UAV
     * @param usersInRange the positions of the users it sees
     * @param neighbours the positions of the UAVs it knows (it is not one of them)
     * @param repulsionGain the repulsion strength, in metres at a distance of 1 m
     * @return {dx, dy}, in metres, where the UAV wants to go from where it is - not capped; {0, 0} if
     *         nothing attracts or repels it
     */
    static double[] desiredDisplacement(Location self, List<Location> usersInRange, List<Location> neighbours, double repulsionGain) {
        double dx = 0;
        double dy = 0;

        if (!usersInRange.isEmpty()) {
            double sumX = 0;
            double sumY = 0;
            for (Location user : usersInRange) {
                sumX += user.getXPos();
                sumY += user.getYPos();
            }
            dx += sumX / usersInRange.size() - self.getXPos();
            dy += sumY / usersInRange.size() - self.getYPos();
        }

        for (Location other : neighbours) {
            double awayX = self.getXPos() - other.getXPos();
            double awayY = self.getYPos() - other.getYPos();
            double distance = Math.sqrt(awayX * awayX + awayY * awayY);
            if (distance < MIN_DISTANCE) {
                // on the same spot there is no direction away from the other UAV: pick one
                double angle = RNG.nextDouble() * 2 * Math.PI;
                awayX = Math.cos(angle);
                awayY = Math.sin(angle);
                distance = MIN_DISTANCE;
            }
            double strength = repulsionGain / (distance * distance);
            dx += awayX / distance * strength;
            dy += awayY / distance * strength;
        }

        return new double[] {dx, dy};
    }
}
