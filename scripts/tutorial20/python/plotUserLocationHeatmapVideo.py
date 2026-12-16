import os
import argparse

import numpy as np
import matplotlib
matplotlib.use('Agg')  # video is rendered to a file, no display is needed
import matplotlib.pyplot as plt
import matplotlib.animation as animation
from matplotlib.lines import Line2D
from matplotlib.patches import Circle, Patch

from config import (get_configuration, get_area_bounds, read_location_log, read_uavs,
                    CELL_NAMES, CELL_COLORS, NEIGHBOUR_CELLS)

LINK_UP_COLOR = 'limegreen'
LINK_DOWN_COLOR = 'red'


def generate_user_location_heatmap_video(scenario=None, num_devices=None, iteration=1, grid_size=40, fps=10,
                                          frame_step=1.0, start=0.0, duration=None, trail=20.0, output_path=None):
    """
    Generates a video of the simulation to check the UAV mobility by eye: the heat map of the users'
    positions, with the searcher UAVs (a star each, in the color of its cell, with its sensing radius (shaded
    disc), its communication radius (dotted circle) and the path of the last `trail` seconds), the compute
    UAVs (triangles, each with its service radius as a dotted circle and its own path) and a line between every
    two neighbouring searchers - thick and green while they are within communication range of each other
    (around the moment they pass each other), thin and red when not.

    The frames are `frame_step` seconds apart (the UAV log has a position per second and a searcher
    flies a lap in ~20 s, so a frame every few seconds would not show the circles); the users are
    logged less often, so every frame shows their latest logged positions.
    """
    config = get_configuration()
    orchestrator_policy = config['orchestrator_policy']
    scenario = scenario or config['scenario_types'][0]
    num_devices = num_devices or config['max_devices']
    bounds = get_area_bounds()
    mid_x = (bounds['x_min'] + bounds['x_max']) / 2
    mid_y = (bounds['y_min'] + bounds['y_max']) / 2

    folder = os.path.join(config['folder_path'], f'ite{iteration}')
    prefix = f'SIMRESULT_DEFAULT_SCENARIO_{orchestrator_policy}_{scenario}_{num_devices}DEVICES'
    user_path = os.path.join(folder, f'{prefix}_USER_LOCATIONS.log')
    uav_path = os.path.join(folder, f'{prefix}_UAV_LOCATIONS.log')
    print(f"Reading user location log -> {user_path}")
    print(f"Reading UAV location log -> {uav_path}")
    try:
        user_data = read_location_log(user_path, id_column='device_id')
        uav_data = read_location_log(uav_path, id_column='uav_id')
    except FileNotFoundError as e:
        print(f"Warning: File not found -> {e.filename}")
        return

    uav_times = np.sort(uav_data['time'].unique())
    end = uav_times[-1] if duration is None else start + duration
    frame_times = np.arange(max(start, uav_times[0]), end + 1e-9, frame_step)
    if len(frame_times) == 0:
        print("No data found in the requested time window, aborting.")
        return

    uavs = read_uavs()
    searchers = [u for u in uavs if u['role'] == 'SEARCHER']
    workers = [u for u in uavs if u['role'] != 'SEARCHER']

    # Positions of every UAV at every logged time: one row per time, one column per UAV id
    uav_x = uav_data.pivot(index='time', columns='uav_id', values='x')
    uav_y = uav_data.pivot(index='time', columns='uav_id', values='y')

    def uav_row(time):
        """Index of the logged UAV time closest to `time`."""
        return int(np.abs(uav_times - time).argmin())

    # The heat map of every logged user time, built once; each frame shows the latest one at or before it
    user_times = np.sort(user_data['time'].unique())
    x_edges = np.linspace(bounds['x_min'], bounds['x_max'], grid_size + 1)
    y_edges = np.linspace(bounds['y_min'], bounds['y_max'], grid_size + 1)
    heatmaps = []
    for t in user_times:
        frame_data = user_data[user_data['time'] == t]
        hist, _, _ = np.histogram2d(frame_data['x'], frame_data['y'], bins=[x_edges, y_edges])
        heatmaps.append(hist.T)
    vmax = max(h.max() for h in heatmaps)

    def heatmap_at(time):
        return heatmaps[max(0, int(np.searchsorted(user_times, time, side='right')) - 1)]

    fig, ax = plt.subplots(figsize=(8.5, 8))
    im = ax.imshow(heatmap_at(frame_times[0]), origin='lower', cmap='YlOrRd', vmin=0, vmax=vmax,
                   extent=[bounds['x_min'], bounds['x_max'], bounds['y_min'], bounds['y_max']])
    fig.colorbar(im, ax=ax, label='# of Clients', fraction=0.046, pad=0.04)
    ax.axvline(mid_x, color='gray', linestyle='--', linewidth=1)
    ax.axhline(mid_y, color='gray', linestyle='--', linewidth=1)

    first = uav_row(frame_times[0])
    worker_ids = [w['id'] for w in workers]
    worker_scatter = ax.scatter(uav_x.iloc[first][worker_ids], uav_y.iloc[first][worker_ids], marker='^', s=60,
                                color='lightgray', edgecolors='black', linewidths=0.6, zorder=3,
                                label=f'Compute UAVs ({len(workers)})')
    # What a compute UAV sees: the users within its service radius (dotted circle), and its path of the last `trail` seconds
    worker_circle = {w['id']: Circle((0, 0), w['service_radius'], fill=False, edgecolor='dimgray', linestyle=':',
                                     linewidth=0.8, alpha=0.5, zorder=2) for w in workers}
    for circle in worker_circle.values():
        ax.add_patch(circle)
    worker_trail = {w['id']: ax.plot([], [], '-', color='dimgray', linewidth=0.9, alpha=0.6, zorder=3)[0] for w in workers}

    star, radius_circle, sensing_disc, trail_line = {}, {}, {}, {}
    for s in searchers:
        color = CELL_COLORS[s['cell']]
        trail_line[s['id']], = ax.plot([], [], '-', color=color, linewidth=1.5, alpha=0.8, zorder=4)
        radius_circle[s['id']] = Circle((0, 0), s['communication_radius'], fill=False, edgecolor=color, linestyle=':',
                                        linewidth=1.2, alpha=0.7, zorder=2)
        ax.add_patch(radius_circle[s['id']])
        sensing_disc[s['id']] = Circle((0, 0), s['sensing_radius'], facecolor=color, edgecolor='none', alpha=0.3, zorder=2)
        ax.add_patch(sensing_disc[s['id']])
        star[s['id']], = ax.plot([], [], '*', color=color, markeredgecolor='black', markersize=16, zorder=6,
                                 label=f"UAV{s['id']} searcher ({CELL_NAMES[s['cell']]})")

    # One line per pair of neighbouring searchers (same row / column of the grid)
    by_cell = {s['cell']: s for s in searchers}
    links = [(by_cell[a], by_cell[b]) for a, b in NEIGHBOUR_CELLS if a in by_cell and b in by_cell]
    link_line = [ax.plot([], [], '-', color=LINK_UP_COLOR, linewidth=2, zorder=5)[0] for _ in links]
    ax.plot([], [], '-', color=LINK_UP_COLOR, linewidth=2, label='searcher link (within communication radius)')
    ax.plot([], [], '--', color=LINK_DOWN_COLOR, linewidth=2, label='searcher link (OUT of range)')

    ax.set_xlim(bounds['x_min'], bounds['x_max'])
    ax.set_ylim(bounds['y_min'], bounds['y_max'])
    ax.set_aspect('equal')
    ax.set_xlabel('X Position (m)')
    ax.set_ylabel('Y Position (m)')
    # a two-line placeholder, so that the layout leaves room for the title the frames set
    title = ax.set_title(f'{scenario} (t = 0 s)\nneighbour links in range: 0 of 4')
    handles, _ = ax.get_legend_handles_labels()
    handles += [Patch(facecolor='gray', alpha=0.3, label=f"sensing radius ({searchers[0]['sensing_radius']} m)"),
                Line2D([], [], color='gray', linestyle=':', label=f"communication radius ({searchers[0]['communication_radius']} m)")]
    ax.legend(handles=handles, loc='upper center', bbox_to_anchor=(0.5, -0.09), ncol=2, fontsize=8)
    fig.tight_layout()

    def update(frame_index):
        time = frame_times[frame_index]
        row = uav_row(time)
        im.set_data(heatmap_at(time))
        worker_scatter.set_offsets(np.column_stack([uav_x.iloc[row][worker_ids], uav_y.iloc[row][worker_ids]]))

        # The trail is the logged positions of the last `trail` seconds
        trail_rows = np.flatnonzero((uav_times >= time - trail) & (uav_times <= uav_times[row]))
        for w in workers:
            worker_circle[w['id']].center = (uav_x.iloc[row][w['id']], uav_y.iloc[row][w['id']])
            worker_trail[w['id']].set_data(uav_x.iloc[trail_rows][w['id']], uav_y.iloc[trail_rows][w['id']])
        for s in searchers:
            x, y = uav_x.iloc[row][s['id']], uav_y.iloc[row][s['id']]
            star[s['id']].set_data([x], [y])
            radius_circle[s['id']].center = (x, y)
            sensing_disc[s['id']].center = (x, y)
            trail_line[s['id']].set_data(uav_x.iloc[trail_rows][s['id']], uav_y.iloc[trail_rows][s['id']])

        in_contact = 0
        for line, (a, b) in zip(link_line, links):
            xa, ya, xb, yb = uav_x.iloc[row][a['id']], uav_y.iloc[row][a['id']], uav_x.iloc[row][b['id']], uav_y.iloc[row][b['id']]
            in_range = np.hypot(xa - xb, ya - yb) <= min(a['communication_radius'], b['communication_radius'])
            line.set_data([xa, xb], [ya, yb])
            line.set_color(LINK_UP_COLOR if in_range else LINK_DOWN_COLOR)
            line.set_linestyle('-' if in_range else '--')
            # a link that is out of range is only hinted at, so that it does not hide the map
            line.set_linewidth(3 if in_range else 1)
            line.set_alpha(1.0 if in_range else 0.35)
            in_contact += in_range
        title.set_text(f'{scenario} (t = {time:.0f} s)\nneighbour links in range: {in_contact} of {len(links)}')
        return [im, worker_scatter, title, *star.values(), *radius_circle.values(), *sensing_disc.values(),
                *worker_circle.values(), *worker_trail.values(), *trail_line.values(), *link_line]

    if not animation.writers.is_available('ffmpeg'):
        print("Error: the ffmpeg binary is needed to write the video (e.g. brew install ffmpeg) - nothing was written")
        plt.close(fig)
        return

    if output_path is None:
        os.makedirs(config['output_folder_path'], exist_ok=True)
        output_path = os.path.join(config['output_folder_path'], f'user_location_heatmap_{scenario}_{num_devices}DEVICES.mp4')

    print(f"Rendering {len(frame_times)} frames ({frame_times[0]:.0f}-{frame_times[-1]:.0f} s, one every {frame_step:g} s, {fps} fps)...")
    ani = animation.FuncAnimation(fig, update, frames=len(frame_times), blit=False)
    ani.save(output_path, writer=animation.FFMpegWriter(fps=fps))
    print(f"Video saved to {output_path}")
    plt.close(fig)


def _parse_args():
    config = get_configuration()
    parser = argparse.ArgumentParser(
        description='Generate a video of the UAVs (searcher circles, links) over the users heat map to check the UAV mobility.')
    parser.add_argument('--scenario', default=None, choices=config['scenario_types'],
                        help='Run to visualize, written <MOBILITY>_<PLACEMENT> (e.g. SEARCHER_GRID_ALL). '
                             'If omitted, a video is generated for every scenario of config.py.')
    parser.add_argument('--num-devices', type=int, nargs='+', default=None,
                        help="Number(s) of mobile devices of the simulation to visualize. "
                             "If omitted, videos are generated for config.py's heatmap_video_devices list.")
    parser.add_argument('--iteration', type=int, default=1, help='Simulation iteration (ite<N>) to visualize.')
    parser.add_argument('--grid-size', type=int, default=40, help='Number of heat map bins per axis.')
    parser.add_argument('--fps', type=int, default=10, help='Frames per second of the generated video.')
    parser.add_argument('--frame-step', type=float, default=1.0,
                        help='Seconds of simulated time between two frames (the UAV log has one position per second).')
    parser.add_argument('--start', type=float, default=0.0, help='Simulation second the video starts at.')
    parser.add_argument('--duration', type=float, default=None,
                        help='Seconds of simulated time to render from --start. Default: up to the end of the run.')
    parser.add_argument('--trail', type=float, default=20.0, help='Seconds of path shown behind every searcher.')
    parser.add_argument('--output', default=None,
                        help='Output video file path (only valid with a single --scenario and --num-devices).')
    return parser.parse_args()


if __name__ == '__main__':
    print("--- Generating: User Location Heat Map Video ---")
    args = _parse_args()
    config = get_configuration()

    scenarios_to_render = [args.scenario] if args.scenario else config['heatmap_video_scenarios']
    device_counts_to_render = args.num_devices if args.num_devices else config['heatmap_video_devices']
    single_output = len(scenarios_to_render) == 1 and len(device_counts_to_render) == 1
    for scenario in scenarios_to_render:
        for num_devices in device_counts_to_render:
            generate_user_location_heatmap_video(scenario=scenario, num_devices=num_devices, iteration=args.iteration,
                                                 grid_size=args.grid_size, fps=args.fps, frame_step=args.frame_step,
                                                 start=args.start, duration=args.duration, trail=args.trail,
                                                 output_path=args.output if single_output else None)
