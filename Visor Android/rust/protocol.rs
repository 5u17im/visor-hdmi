use std::net::Ipv4Addr;

pub(crate) const MAX_HEADER_BYTES: usize = 13 * 1024;
const MAX_FRAME_BYTES: usize = 4 * 1024 * 1024;

#[derive(Debug, PartialEq, Eq)]
pub(crate) struct FrameHeader {
    pub(crate) body_offset: usize,
    pub(crate) length: usize,
}

#[derive(Debug, PartialEq, Eq)]
pub(crate) enum FrameError {
    Boundary,
    Headers,
    Length,
}

pub(crate) fn frame_header(bytes: &[u8]) -> Result<Option<FrameHeader>, FrameError> {
    let mut lines = bytes.split_inclusive(|&byte| byte == b'\n');
    let mut offset = 0;
    let mut boundary = false;
    let mut length = None;
    let mut count = 0;
    for line in lines.by_ref() {
        if line.len() > 1024 {
            return Err(FrameError::Headers);
        }
        let Some(line_without_lf) = line.strip_suffix(b"\n") else {
            break;
        };
        let line_text = line_without_lf
            .strip_suffix(b"\r")
            .unwrap_or(line_without_lf);
        offset += line.len();
        if !boundary {
            if line_text.is_empty() && offset == line.len() {
                continue;
            }
            if line_text != b"--frame" {
                return Err(FrameError::Boundary);
            }
            boundary = true;
            continue;
        }
        count += 1;
        if count > 12 {
            return Err(FrameError::Headers);
        }
        if line_text.is_empty() {
            return length
                .map(|length| {
                    Some(FrameHeader {
                        body_offset: offset,
                        length,
                    })
                })
                .ok_or(FrameError::Length);
        }
        let Some(colon) = line_text.iter().position(|&byte| byte == b':') else {
            return Err(FrameError::Headers);
        };
        if line_text[..colon].eq_ignore_ascii_case(b"content-length") {
            if length.is_some() {
                return Err(FrameError::Length);
            }
            length = std::str::from_utf8(&line_text[colon + 1..])
                .ok()
                .and_then(|value| value.trim().parse::<usize>().ok())
                .filter(|value| (1..=MAX_FRAME_BYTES).contains(value));
            if length.is_none() {
                return Err(FrameError::Length);
            }
        }
    }
    if bytes.len() >= MAX_HEADER_BYTES {
        return Err(FrameError::Headers);
    }
    Ok(None)
}

pub(crate) fn private_ipv4(value: &str) -> bool {
    value
        .parse::<Ipv4Addr>()
        .is_ok_and(|address| address.is_private())
}

pub(crate) fn discovery_reply(value: &str, nonce: &str, port: u16) -> bool {
    let mut fields = value.split(' ');
    fields.next() == Some("PUENTE_HDMI_HERE_V1")
        && fields.next() == Some(nonce)
        && fields.next() == Some(port.to_string().as_str())
        && fields.next().is_none()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn multipart_frames_accept_partial_headers_and_preserve_body_offset() {
        let frame = b"\r\n--frame\r\nContent-Type: image/jpeg\r\nCONTENT-LENGTH: 5\r\n\r\nimage";
        assert_eq!(frame_header(&frame[..47]), Ok(None));
        let parsed = frame_header(frame).unwrap().unwrap();
        assert_eq!(parsed.length, 5);
        assert_eq!(&frame[parsed.body_offset..], b"image");
    }

    #[test]
    fn rejects_unbounded_or_ambiguous_frames() {
        assert_eq!(frame_header(b"--wrong\r\n"), Err(FrameError::Boundary));
        assert_eq!(
            frame_header(b"--frame\r\nContent-Length: 4194305\r\n\r\n"),
            Err(FrameError::Length)
        );
        assert_eq!(
            frame_header(b"--frame\nContent-Length: 4\nContent-Length: 8\n\n"),
            Err(FrameError::Length)
        );
        assert_eq!(frame_header(&[b'x'; 1025]), Err(FrameError::Headers));
    }

    #[test]
    fn discovery_matches_session_and_port_and_requires_a_private_ipv4() {
        assert!(discovery_reply("PUENTE_HDMI_HERE_V1 abc 8766", "abc", 8766));
        assert!(!discovery_reply(
            "PUENTE_HDMI_HERE_V1 abc 8766 extra",
            "abc",
            8766
        ));
        assert!(!discovery_reply(
            "PUENTE_HDMI_HERE_V1 old 8766",
            "abc",
            8766
        ));
        assert!(private_ipv4("192.168.0.1"));
        assert!(!private_ipv4("192.168.000.1"));
        assert!(!private_ipv4("127.0.0.1"));
    }
}
