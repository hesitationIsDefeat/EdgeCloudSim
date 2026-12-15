import os
import argparse

import numpy as np
import matplotlib
matplotlib.use('Agg')  # the figure is rendered to a file, no display is needed
import matplotlib.pyplot as plt

from config import (get_configuration, get_area_bounds, read_location_log, read_uavs,
                    CELL_NAMES, CELL_COLORS)


def plot_searcher_coverage_heatmap(scenario=None, num_devices=None, iteration=1, resolution=10.0, output_path=None):
    """
    Heat map of how well the searcher UAVs SENSE the map over a whole simulation run - an event at a
    point is detected while a searcher has it within its sensing radius. Left: the share of the logged time
    at least one searcher had every point of the map in sensing range. Right: the longest stretch every
    point went without one (the worst-case wait for a searcher to come by - an event that starts at the
    worst moment is detected that long after it starts); the points that are never sensed are gray. The
    paths of the searchers and the borders of the grid cells are drawn on top, and a summary is printed.

    It is computed from the UAV position log (one position per second), so it shows what the searchers
    did in the simulation, not what the geometry of the circles promises.
    """
    config = get_configuration()
    scenario = scenario or config['scenario_types'][0]
    num_devices = num_devices or config['min_devices']  # the searchers do not depend on the users
    bounds = get_area_bounds()

    file_name = f"SIMRESULT_DEFAULT_SCENARIO_{config['orchestrator_policy']}_{scenario}_{num_devices}DEVICES_UAV_LOCATIONS.log"
    file_path = os.path.join(config['folder_path'], f'ite{iteration}', file_name)
    print(f"Reading UAV location log -> {file_path}")
    try:
        data = read_location_log(file_path, id_column='uav_id')
    except FileNotFoundError:
        print(f"Warning: File not found -> {file_path}")
        return

    searchers = [u for u in read_uavs() if u['role'] == 'SEARCHER' and u['sensing_radius'] > 0]
    if not searchers:
        print("No searcher UAV with a <sensing_radius> in edge_devices.xml, nothing to plot.")
        return
    uav_x = data.pivot(index='time', columns='uav_id', values='x')
    uav_y = data.pivot(index='time', columns='uav_id', values='y')
    times = uav_x.index.to_numpy()

    # Centers of the map's resolution x resolution squares
    xs = np.arange(bounds['x_min'] + resolution / 2, bounds['x_max'], resolution)
    ys = np.arange(bounds['y_min'] + resolution / 2, bounds['y_max'], resolution)
    grid_x, grid_y = np.meshgrid(xs, ys)

    sensed_time = np.zeros(grid_x.shape)   # number of logged moments every point was sensed
    sensed_share = np.zeros(len(times))    # share of the map sensed at each logged moment
    last_sensed = np.full(grid_x.shape, times[0] - (times[1] - times[0]))  # the run is taken to start sensing nothing
    longest_gap = np.zeros(grid_x.shape)
    for i, time in enumerate(times):
        sensed = np.zeros(grid_x.shape, dtype=bool)
        for s in searchers:
            dx = grid_x - uav_x[s['id']].iloc[i]
            dy = grid_y - uav_y[s['id']].iloc[i]
            sensed |= dx * dx + dy * dy <= s['sensing_radius'] ** 2
        sensed_time += sensed
        sensed_share[i] = sensed.mean()
        longest_gap = np.where(sensed, np.maximum(longest_gap, time - last_sensed), longest_gap)
        last_sensed = np.where(sensed, time, last_sensed)
    longest_gap = np.maximum(longest_gap, times[-1] - last_sensed)  # the wait up to the end of the run
    sensed_time /= len(times)
    never_sensed = sensed_time == 0

    print(f"Map sensed by the searchers, over {len(times)} logged seconds (sensing radius {searchers[0]['sensing_radius']} m):")
    print(f"  at any one moment: {100 * sensed_share.mean():.1f}% of the map on average "
          f"({100 * sensed_share.min():.1f}% at worst, {100 * sensed_share.max():.1f}% at best)")
    print(f"  at some moment: {100 * np.mean(~never_sensed):.1f}% of the map; never: {100 * np.mean(never_sensed):.1f}%")
    sensed_gaps = longest_gap[~never_sensed]
    if sensed_gaps.size:
        # the maximum is set by the few points at the edge of the swept area that are sensed once in the whole run
        print(f"  where it is sensed, the longest wait for a searcher is {np.median(sensed_gaps):.1f} s for half of those points, "
              f"{np.percentile(sensed_gaps, 95):.1f} s for 95% of them ({sensed_gaps.max():.0f} s at most)")

    fig, axes = plt.subplots(1, 2, figsize=(15, 7.2))
    extent = [bounds['x_min'], bounds['x_max'], bounds['y_min'], bounds['y_max']]
    gap_cmap = plt.get_cmap('plasma').copy()
    gap_cmap.set_bad('lightgray')
    # The color scale of the waits ends at the 95th percentile (the few edge points sensed once would else set it)
    gap_vmax = max(1.0, np.percentile(sensed_gaps, 95)) if sensed_gaps.size else 1.0
    panels = [
        (axes[0], 100 * sensed_time, 'Time sensed by at least one searcher (%)', plt.get_cmap('viridis'), 0, max(1.0, 100 * sensed_time.max()), 'neither'),
        (axes[1], np.ma.masked_where(never_sensed, longest_gap), 'Longest time without a searcher in sensing range (s)', gap_cmap,
         0, gap_vmax, 'max'),
    ]
    for ax, values, label, cmap, vmin, vmax, extend in panels:
        im = ax.imshow(values, origin='lower', cmap=cmap, vmin=vmin, vmax=vmax, extent=extent)
        fig.colorbar(im, ax=ax, label=label, fraction=0.046, pad=0.04, extend=extend)
        ax.axvline((bounds['x_min'] + bounds['x_max']) / 2, color='white', linestyle='--', linewidth=1)
        ax.axhline((bounds['y_min'] + bounds['y_max']) / 2, color='white', linestyle='--', linewidth=1)
        for s in searchers:
            ax.plot(uav_x[s['id']], uav_y[s['id']], '-', color=CELL_COLORS[s['cell']], linewidth=1.5,
                    label=f"UAV{s['id']} path ({CELL_NAMES[s['cell']]})")
        ax.set_xlabel('X Position (m)')
        ax.set_ylabel('Y Position (m)')
        ax.set_aspect('equal')
    axes[0].set_title(f"Sensed by the searchers ({100 * sensed_share.mean():.0f}% of the map at any moment, "
                      f"{100 * np.mean(~never_sensed):.0f}% at some moment)")
    axes[1].set_title('Wait for a searcher (gray = never sensed, scale capped at the 95th percentile)')
    axes[0].legend(loc='upper center', bbox_to_anchor=(0.5, -0.1), ncol=2, fontsize=8)
    fig.suptitle(f'{scenario} ({num_devices} users, ite{iteration})')
    fig.tight_layout()

    if output_path is None:
        os.makedirs(config['output_folder_path'], exist_ok=True)
        output_path = os.path.join(config['output_folder_path'], f'searcher_coverage_heatmap_{scenario}.png')
    fig.savefig(output_path, dpi=150, bbox_inches='tight')  # keeps the legend below the maps
    print(f"Figure saved to {output_path}")
    plt.close(fig)


def _parse_args():
    config = get_configuration()
    parser = argparse.ArgumentParser(description='Heat map of how long every point of the map is in sensing range of the searcher UAVs, and of the waits in between.')
    parser.add_argument('--scenario', default=None, choices=config['scenario_types'],
                        help='Run to plot, written <MOBILITY>_<PLACEMENT> (e.g. SEARCHER_GRID_SINGLE). Default: the first one.')
    parser.add_argument('--num-devices', type=int, default=None,
                        help="Number of mobile devices of the run to read (the searchers do not depend on it). Default: min_devices.")
    parser.add_argument('--iteration', type=int, default=1, help='Simulation iteration (ite<N>) to plot.')
    parser.add_argument('--resolution', type=float, default=10.0, help='Side (m) of the map squares the coverage is computed for.')
    parser.add_argument('--output', default=None, help='Output image file path.')
    return parser.parse_args()


if __name__ == '__main__':
    print("--- Generating: Searcher Coverage Heat Map ---")
    args = _parse_args()
    plot_searcher_coverage_heatmap(scenario=args.scenario, num_devices=args.num_devices, iteration=args.iteration,
                                   resolution=args.resolution, output_path=args.output)
