import os
import xml.etree.ElementTree as ET

import pandas as pd

# ONAT: tutorial20 plots one line per entry of default_config.properties's
# service_placement_policies (legends/colors/markers below are all derived from it - adding a
# new policy there is enough; no python changes needed).
# The UAV mobility option is held fixed (the first uav_mobility_options entry) and only
# appears in the SIMRESULT_*_<MOBILITY>_<PLACEMENT>_* file names MainApp.java writes.
# plotSearcherTrajectories.py is the one plot of this tutorial that is about the mobility itself.
_CONFIG_DIR = os.path.join(os.path.dirname(__file__), '..', 'config')
_PROPERTIES_PATH = os.path.join(_CONFIG_DIR, 'default_config.properties')
_EDGE_DEVICES_XML_PATH = os.path.join(_CONFIG_DIR, 'edge_devices.xml')
_APPLICATIONS_XML_PATH = os.path.join(_CONFIG_DIR, 'applications.xml')
_ROOT_CONFIG_DIR = os.path.join(os.path.dirname(__file__), '..', '..', '..', 'config')
_TUTORIAL_NAMES_PATH = os.path.join(_ROOT_CONFIG_DIR, 'tutorial_names.properties')

# Cycled by index so any number of scenarios gets a distinct color/marker automatically.
_COLOR_PALETTE = [
    [0.55, 0, 0],
    [0, 0.15, 0.6],
    [0, 0.6, 0.2],
    [0.6, 0.4, 0],
    [0.4, 0, 0.6],
    [0, 0.5, 0.5],
]
_BW_MARKER_PALETTE = ['-k*', '-ko', '-kv', '-ks', '-k^', '-kd']
_COLOR_MARKER_PALETTE = ['-*', '-o', '-v', '-s', '-^', '-d']


def _parse_uav_mobility_options(properties_path):
    """Reads the comma separated uav_mobility_options list from default_config.properties."""
    with open(properties_path, 'r') as f:
        for line in f:
            line = line.strip()
            if line.startswith('uav_mobility_options='):
                return [opt.strip() for opt in line.split('=', 1)[1].split(',') if opt.strip()]
    raise ValueError(f"uav_mobility_options not found in {properties_path}")


def _parse_service_placement_policies(properties_path):
    """
    Reads the comma separated service_placement_policies list from default_config.properties.
    Falls back to ALL when absent, mirroring SimSettings (Java)'s default.
    """
    with open(properties_path, 'r') as f:
        for line in f:
            line = line.strip()
            if line.startswith('service_placement_policies='):
                policies = [p.strip() for p in line.split('=', 1)[1].split(',') if p.strip()]
                return policies or ['ALL']
    return ['ALL']


def _parse_property(properties_path, key):
    """Reads a single `key=value` line from default_config.properties, or None if absent."""
    with open(properties_path, 'r') as f:
        for line in f:
            line = line.strip()
            if line.startswith(f'{key}='):
                return line.split('=', 1)[1].strip()
    return None


def _get_orchestrator_policy(properties_path):
    """
    Reads orchestrator_policies from default_config.properties and returns the first
    entry - this must match the orchestratorPolicy segment MainApp.java embeds in every
    SIMRESULT_* log file name, so plotting scripts never hardcode a stale policy name.
    """
    value = _parse_property(properties_path, 'orchestrator_policies')
    if not value:
        raise ValueError(f"orchestrator_policies not found in {properties_path}")
    return value.split(',')[0].strip()


def _get_application_names(applications_xml_path):
    """
    Reads every <application name="..."> from applications.xml, in document order - this
    must match the app-type segment SimLogger embeds in every per-app *_GENERIC.log file
    name, so plotting scripts never hardcode a stale/incomplete application list.
    """
    root = ET.parse(applications_xml_path).getroot()
    names = [app.get('name') for app in root.findall('application')]
    if not names:
        raise ValueError(f"No <application> found in {applications_xml_path}")
    return names


def _make_app_label(app_name):
    """Turns 'DISASTER_MAP_FUSION' into 'Disaster Map Fusion' for plot labels."""
    return app_name.replace('_', ' ').title()


# ---- Searcher UAV helpers, shared by the mobility plots (plotSearcherTrajectories.py,
# ---- plotSearcherCoverageHeatmap.py, plotUserLocationHeatmapVideo.py) ----

# Defaults of a UAV whose host in edge_devices.xml has no <speed> / <service_radius> tag (see UAV.java)
DEFAULT_SERVICE_RADIUS = 100
DEFAULT_SPEED = 15
# Searcher cells, numbered row by row from the top left (see SearcherGrid.java): 2 * row + column
CELL_NAMES = ['top-left', 'top-right', 'bottom-left', 'bottom-right']
CELL_COLORS = ['tab:blue', 'tab:orange', 'tab:green', 'tab:red']
# Neighbouring cells (same row / same column, no diagonals), as indices into CELL_NAMES
NEIGHBOUR_CELLS = [(0, 1), (2, 3), (0, 2), (1, 3)]


def get_area_bounds():
    """The map's bounds in meters, read from the *_bound values of default_config.properties."""
    return {
        'x_min': float(_parse_property(_PROPERTIES_PATH, 'western_bound')),
        'x_max': float(_parse_property(_PROPERTIES_PATH, 'eastern_bound')),
        'y_min': float(_parse_property(_PROPERTIES_PATH, 'southern_bound')),
        'y_max': float(_parse_property(_PROPERTIES_PATH, 'northern_bound')),
    }


def read_location_log(file_path, id_column):
    """
    Reads a *_USER_LOCATIONS.log or *_UAV_LOCATIONS.log file (generated by SimLogger): a
    '#auto generated file!' header followed by rows of time;id;x_pos;y_pos
    """
    data = pd.read_csv(file_path, sep=';', header=None, skiprows=1, names=['time', id_column, 'x', 'y'])
    # The UAV log's times come from repeated rescheduling (1.000002, 2.000004, ...), so round them
    # to line up with the times of the user log
    data['time'] = data['time'].round(2)
    return data


def read_uavs():
    """
    Reads the UAVs of edge_devices.xml in host id order (datacenter by datacenter, as the Java side
    numbers them): dicts with 'id', 'role' ('SEARCHER' or 'WORKER'), 'speed', 'service_radius' (to users),
    'communication_radius' (to other UAVs, the service radius when not declared), 'sensing_radius' (to events,
    0 when not declared), 'altitude' (0 when not declared) and 'cell' - the index into CELL_NAMES of the cell the
    host's datacenter lies in.
    """
    bounds = get_area_bounds()
    mid_x = (bounds['x_min'] + bounds['x_max']) / 2
    mid_y = (bounds['y_min'] + bounds['y_max']) / 2
    uavs = []
    host_id = 0
    for datacenter in ET.parse(_EDGE_DEVICES_XML_PATH).getroot().findall('datacenter'):
        x = float(datacenter.find('location/x_pos').text)
        y = float(datacenter.find('location/y_pos').text)
        cell = (0 if y >= mid_y else 2) + (1 if x >= mid_x else 0)
        for host in datacenter.iter('host'):
            service_radius = int(host.findtext('service_radius') or DEFAULT_SERVICE_RADIUS)
            uavs.append({
                'id': host_id,
                'role': (host.findtext('role') or 'WORKER').strip().upper(),
                'speed': int(host.findtext('speed') or DEFAULT_SPEED),
                'service_radius': service_radius,
                'communication_radius': int(host.findtext('communication_radius') or service_radius),
                'sensing_radius': int(host.findtext('sensing_radius') or 0),
                'altitude': int(host.findtext('altitude') or 0),
                'cell': cell,
            })
            host_id += 1
    return uavs


def _load_tutorial_display_name(tutorial_key):
    """Reads config/tutorial_names.properties; falls back to the key itself if missing."""
    try:
        with open(_TUTORIAL_NAMES_PATH, 'r') as f:
            for line in f:
                line = line.strip()
                if not line or line.startswith('#'):
                    continue
                key, _, value = line.partition('=')
                if key.strip() == tutorial_key:
                    return value.strip()
    except FileNotFoundError:
        pass
    return tutorial_key


def get_configuration():
    """
    Returns a dictionary containing all simulation and plotting parameters.
    Equivalent to getConfiguration.m.
    """
    mobility_options = _parse_uav_mobility_options(_PROPERTIES_PATH)
    mobility_option = mobility_options[0]
    if len(mobility_options) > 1:
        print(f"Warning: plotting only the first uav_mobility_options entry ({mobility_option}); "
              f"ignoring {', '.join(mobility_options[1:])}")
    placement_policies = _parse_service_placement_policies(_PROPERTIES_PATH)
    # ONAT: one line per service placement policy. The scenario name is the
    # "<MOBILITY>_<PLACEMENT>" segment embedded in every SIMRESULT_* file name, while the
    # legend only shows the placement policy, since that is what the lines compare.
    scenario_types = [f'{mobility_option}_{p}' for p in placement_policies]
    legends = list(placement_policies)
    num_scenarios = len(scenario_types)
    application_names = _get_application_names(_APPLICATIONS_XML_PATH)

    config = {
        'folder_path': '../../../sim_results/tutorial20',
        'orchestrator_policy': _get_orchestrator_policy(_PROPERTIES_PATH),
        'application_names': application_names,
        'application_labels': [_make_app_label(name) for name in application_names],
        'output_folder_path': os.path.join(
            os.environ.get('PLOT_RUN_DIR', '../../../sim_results/tutorial20'),
            _load_tutorial_display_name('tutorial20')),
        'num_iterations': 10,
        'x_tick_interval': 1,
        'scenario_types': scenario_types,
        'legends': legends,
        'figure_position': [6, 3, 15, 15],  # [left, bottom, width, height] in centimeters
        'font_sizes': [13, 12, 12],  # [xy_label, legend, xy_axis_ticks]
        'x_axis_label': 'Number of Clients',
        'min_devices': 100,
        'step_devices': 100,
        'max_devices': 800,
        # ONAT: device counts to render heat map videos for (plotUserLocationHeatmapVideo.py),
        # used instead of sweeping every step_devices increment since videos are expensive to generate.
        'heatmap_video_devices': [800],
        # ONAT: tutorial20 only lists searcher mobility policies in uav_mobility_options (see
        # default_config.properties) - this filter is a no-op here but left in place so pasting a
        # NO/RANDOM entry back in for comparison doesn't also need a python change.
        'heatmap_video_scenarios': [] if mobility_option in ('NO', 'RANDOM') else list(scenario_types),
        'use_scientific_notation_x_axis': False, # For future use
        'save_figure_as_pdf': True,
        'plot_confidence_interval': True,
        'use_color': True,
        # Colors for plots
        'colors': [_COLOR_PALETTE[i % len(_COLOR_PALETTE)] for i in range(num_scenarios)],
        # Line styles and markers for colorless plots
        'bw_markers': [_BW_MARKER_PALETTE[i % len(_BW_MARKER_PALETTE)] for i in range(num_scenarios)],
        # Line styles and markers for colorful plots
        'color_markers': [_COLOR_MARKER_PALETTE[i % len(_COLOR_MARKER_PALETTE)] for i in range(num_scenarios)]
    }
    return config
