use std::ffi::c_void;

const FULL: i32 = 0;
const HANDLE: i32 = 1;

pub(crate) fn select_task(entries: &[i32]) -> i32 {
    let mut visible = entries.iter().copied().filter(|&id| id > 0);
    if let Some(id) = visible.next() {
        return if visible.next().is_some() { -2 } else { id };
    }
    let mut hidden = entries.iter().copied().filter(|&id| id < 0);
    match (hidden.next(), hidden.next()) {
        (Some(id), None) => id.saturating_neg(),
        (None, _) => 0,
        _ => -2,
    }
}

fn dock_mode(preference: i32, overlaps: bool, revealed: bool) -> i32 {
    if preference == 1 || !overlaps || revealed {
        FULL
    } else {
        HANDLE
    }
}

fn window_bounds(width: i32, height: i32, reserved: i32) -> u64 {
    if !(320..=65535).contains(&width) || !(240..=65535).contains(&height) {
        return 0;
    }
    let margin = (width.min(height) / 28).clamp(8, 48);
    let available = height - reserved.clamp(0, height / 3) - 2 * margin;
    let w = width * 3 / 4;
    let h = (available * 9 / 10).max(1);
    let x = (width - w) / 2;
    let y = margin;
    ((x as u64) << 48) | ((y as u64) << 32) | (((x + w) as u64) << 16) | ((y + h) as u64)
}

#[no_mangle]
pub extern "system" fn Java_local_puentehdmi_visor_TaskbarPolicy_dockMode(
    _: *mut c_void,
    _: *mut c_void,
    preference: i32,
    overlaps: u8,
    revealed: u8,
) -> i32 {
    dock_mode(preference, overlaps != 0, revealed != 0)
}

#[no_mangle]
pub extern "system" fn Java_local_puentehdmi_visor_TaskbarPolicy_windowBounds(
    _: *mut c_void,
    _: *mut c_void,
    width: i32,
    height: i32,
    reserved: i32,
) -> i64 {
    window_bounds(width, height, reserved) as i64
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_visible_task_takes_priority_over_hidden_duplicates() {
        assert_eq!(select_task(&[-2758, 2759]), 2759);
        assert_eq!(select_task(&[-2758]), 2758);
        assert_eq!(select_task(&[2758, 2759]), -2);
        assert_eq!(select_task(&[-2758, -2759]), -2);
        assert_eq!(select_task(&[]), 0);
    }

    #[test]
    fn only_hides_when_an_app_occupies_the_bar() {
        assert_eq!(dock_mode(0, false, false), FULL);
        assert_eq!(dock_mode(0, true, false), HANDLE);
        assert_eq!(dock_mode(0, true, true), FULL);
        assert_eq!(dock_mode(1, true, false), FULL);
    }

    #[test]
    fn app_window_reserves_space_below_it() {
        let bounds = window_bounds(2560, 1440, 80);
        let left = bounds >> 48;
        let right = (bounds >> 16) & 65535;
        let top = (bounds >> 32) & 65535;
        let bottom = bounds & 65535;
        assert!(left > 0 && right < 2560);
        assert!(top < bottom && bottom < 1360);
        assert_eq!(window_bounds(0, 1440, 80), 0);
    }
}
