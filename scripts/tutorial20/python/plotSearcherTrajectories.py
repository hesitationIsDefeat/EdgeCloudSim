import os
import argparse

import numpy as np
import matplotlib
matplotlib.use('Agg')  # the figure is rendered to a file, no display is needed
import matplotlib.pyplot as plt
from matplotlib.patches import Circle

from config import (get_configuration, get_area_bounds, read_location_log, read_uavs,
                    CELL_NAMES, CELL_COLORS, NEIGHBOUR_CELLS)


def _rotation_direction(x, y):
    """'counter-clockwise' or 'clockwise' (y pointing up), from the signed area the positions sweep around their mean."""
    cx, cy = x.mean(), y.mean()
    area = np.sum((x[:-1] - cx) * (y[1:] - cy) - (x[1:] - cx) * (y[:-1] - cy))
    return 'counter-clockwise' if area > 0 else 'clockwise'


def plot_searcher_trajectories(scenario=None, num_devices=None, iteration=1, duration=120.0, output_path=None):
    """
    Plots what the searcher UAVs actually did in a simulation run: their paths on the map with the
    borders of the grid cells and the communication and sensing radii around their start, and, next to it, the distance
    between every two neighbouring searchers over time against the communication radius (it has to stay
    under it for the searchers to be able to talk to each other).
    """
    config = get_configuration()
    scenario = scenario or config['scenario_types'][0]
    num_devices = num_devices or config['min_devices']  # the searchers do not depend on the users

    bounds = get_area_bounds()
    west, east, south, north = bounds['x_min'], bounds['x_max'], bounds['y_min'], bounds['y_max']
    mid_x, mid_y = (west + east) / 2, (south + north) / 2

    file_name = f"SIMRESULT_DEFAULT_SCENARIO_{config['orchestrator_policy']}_{scenario}_{num_devices}DEVICES_UAV_LOCATIONS.log"
    file_path = os.path.join(config['folder_path'], f'ite{iteration}', file_name)
    print(f"Reading UAV location log -> {file_path}")
    try:
        data = read_location_log(file_path, id_column='uav_id')
    except FileNotFoundError:
        print(f"Warning: File not found -> {file_path}")
        return
    data = data[data['time'] <= duration]

    uavs = read_uavs()
    searchers = [u for u in uavs if u['role'] == 'SEARCHER']
    workers = [u for u in uavs if u['role'] != 'SEARCHER']

    fig, (ax_map, ax_dist) = plt.subplots(1, 2, figsize=(14, 6.5), gridspec_kw={'width_ratios': [1, 1]})

    # ---- map: cell borders, compute UAVs, searcher paths ----
    ax_map.axvline(mid_x, color='gray', linestyle='--', linewidth=1)
    ax_map.axhline(mid_y, color='gray', linestyle='--', linewidth=1)
    for worker in workers:
        rows = data[data['uav_id'] == worker['id']].sort_values('time')
        if not rows.empty:
            ax_map.plot(rows['x'], rows['y'], '-', color='dimgray', linewidth=0.8, alpha=0.6, zorder=2)
            ax_map.scatter(rows['x'].iloc[0], rows['y'].iloc[0], marker='^', s=45, color='lightgray',
                           edgecolors='black', linewidths=0.5, zorder=3,
                           label='Compute UAVs (triangle = first position, line = path)' if worker is workers[0] else None)

    positions = {}
    for searcher in searchers:
        rows = data[data['uav_id'] == searcher['id']].sort_values('time')
        positions[searcher['id']] = rows
        color = CELL_COLORS[searcher['cell']]
        direction = _rotation_direction(rows['x'].to_numpy(dtype=float), rows['y'].to_numpy(dtype=float))
        ax_map.plot(rows['x'], rows['y'], '-o', color=color, markersize=3, linewidth=1,
                    label=f"UAV{searcher['id']} ({CELL_NAMES[searcher['cell']]}, {direction})", zorder=3)
        # where the searcher is at the first logged time, and what it reaches from there
        first = rows.iloc[0]
        ax_map.scatter(first['x'], first['y'], marker='*', s=220, color=color, edgecolors='black', zorder=4)
        ax_map.add_patch(Circle((first['x'], first['y']), searcher['communication_radius'], fill=False, edgecolor=color,
                                linestyle=':', linewidth=1.2, zorder=1))
        if searcher['sensing_radius'] > 0:
            ax_map.add_patch(Circle((first['x'], first['y']), searcher['sensing_radius'], facecolor=color, alpha=0.25,
                                    edgecolor='none', zorder=1))

    ax_map.set_xlim(west, east)
    ax_map.set_ylim(south, north)
    ax_map.set_aspect('equal')
    ax_map.set_xlabel('X Position (m)')
    ax_map.set_ylabel('Y Position (m)')
    ax_map.set_title(f'Searcher UAV paths, first {duration:.0f} s\n(star = first position, dotted = communication radius,\nshaded = sensing radius)', fontsize=10)
    ax_map.legend(loc='upper center', bbox_to_anchor=(0.5, -0.1), ncol=2, fontsize=8)

    # ---- distance between neighbouring searchers ----
    # The mirrored pairs (top row/bottom row, left column/right column) are always exactly as far apart,
    # so the second of each is drawn as dots on top of the line of the first - else it would be hidden
    pair_styles = [{'color': 'tab:blue', 'linewidth': 4}, {'color': 'navy', 'linestyle': 'None', 'marker': 'o', 'markersize': 3},
                   {'color': 'tab:orange', 'linewidth': 4}, {'color': 'saddlebrown', 'linestyle': 'None', 'marker': 'o', 'markersize': 3}]
    by_cell = {s['cell']: s for s in searchers}
    for (cell_a, cell_b), style in zip(NEIGHBOUR_CELLS, pair_styles):
        if cell_a not in by_cell or cell_b not in by_cell:
            continue
        a, b = by_cell[cell_a], by_cell[cell_b]
        rows_a, rows_b = positions[a['id']].set_index('time'), positions[b['id']].set_index('time')
        times = rows_a.index.intersection(rows_b.index)
        distance = np.hypot(rows_a.loc[times, 'x'] - rows_b.loc[times, 'x'], rows_a.loc[times, 'y'] - rows_b.loc[times, 'y'])
        ax_dist.plot(times, distance, label=f"{CELL_NAMES[cell_a]} - {CELL_NAMES[cell_b]} (max {distance.max():.0f} m)", **style)
    if searchers:
        link_radius = min(s['communication_radius'] for s in searchers)
        ax_dist.axhline(link_radius, color='black', linestyle='--', label=f'communication radius ({link_radius} m)')
    ax_dist.set_xlabel('Time (s)')
    ax_dist.set_ylabel('Distance between neighbouring searchers (m)')
    ax_dist.set_title('Neighbours are in range only around their meeting, once a lap', fontsize=11)
    ax_dist.set_ylim(bottom=0)
    ax_dist.legend(loc='upper center', bbox_to_anchor=(0.5, -0.1), ncol=2, fontsize=8)
    ax_dist.grid(True, alpha=0.3)

    fig.suptitle(f'{scenario} ({num_devices} users, ite{iteration})')
    fig.tight_layout()

    if output_path is None:
        os.makedirs(config['output_folder_path'], exist_ok=True)
        output_path = os.path.join(config['output_folder_path'], f'searcher_trajectories_{scenario}.png')
    fig.savefig(output_path, dpi=150)
    print(f"Figure saved to {output_path}")
    plt.close(fig)


def _parse_args():
    config = get_configuration()
    parser = argparse.ArgumentParser(description='Plot the paths of the searcher UAVs and the distances between neighbouring searchers.')
    parser.add_argument('--scenario', default=None, choices=config['scenario_types'],
                        help='Run to plot, written <MOBILITY>_<PLACEMENT> (e.g. SEARCHER_GRID_ALL). Default: the first one.')
    parser.add_argument('--num-devices', type=int, default=None,
                        help="Number of mobile devices of the run to read (the searchers do not depend on it). Default: min_devices.")
    parser.add_argument('--iteration', type=int, default=1, help='Simulation iteration (ite<N>) to plot.')
    parser.add_argument('--duration', type=float, default=120.0, help='Seconds of the run to plot, from its start.')
    parser.add_argument('--output', default=None, help='Output image file path.')
    return parser.parse_args()


if __name__ == '__main__':
    print("--- Generating: Searcher UAV Trajectories ---")
    args = _parse_args()
    plot_searcher_trajectories(scenario=args.scenario, num_devices=args.num_devices, iteration=args.iteration,
                               duration=args.duration, output_path=args.output)
