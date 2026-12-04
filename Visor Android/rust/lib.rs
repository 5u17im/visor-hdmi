mod protocol;
mod taskbar;

use jni::errors::Error as JniError;
use jni::objects::{JByteArray, JClass, JIntArray, JObject, JString, JValue};
use jni::sys::{jboolean, jbyteArray, jint, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use protocol::{FrameError, MAX_HEADER_BYTES};

#[derive(Debug)]
enum StreamError {
    Java(JniError),
    Invalid(FrameError),
    Closed,
}

impl From<JniError> for StreamError {
    fn from(error: JniError) -> Self {
        Self::Java(error)
    }
}

fn read_frame<'local>(
    env: &mut JNIEnv<'local>,
    stream: &JObject<'local>,
    scratch: &JByteArray<'local>,
) -> Result<JByteArray<'local>, StreamError> {
    env.call_method(
        stream,
        "mark",
        "(I)V",
        &[JValue::Int(MAX_HEADER_BYTES as jint)],
    )?;
    let scratch_object = scratch.as_ref();
    let mut header = Vec::with_capacity(512);
    let mut preview = [0i8; 512];
    let frame = loop {
        let wanted = preview.len().min(MAX_HEADER_BYTES - header.len());
        if wanted == 0 {
            return Err(StreamError::Invalid(FrameError::Headers));
        }
        let read = env
            .call_method(
                stream,
                "read",
                "([BII)I",
                &[
                    JValue::Object(scratch_object),
                    JValue::Int(0),
                    JValue::Int(wanted as jint),
                ],
            )?
            .i()?;
        if read <= 0 {
            return Err(StreamError::Closed);
        }
        let read = read as usize;
        if read > wanted {
            return Err(StreamError::Invalid(FrameError::Headers));
        }
        env.get_byte_array_region(scratch, 0, &mut preview[..read])?;
        header.extend(preview[..read].iter().map(|&byte| byte as u8));
        if let Some(parsed) = protocol::frame_header(&header).map_err(StreamError::Invalid)? {
            break parsed;
        }
    };
    // The preview may contain JPEG bytes. Reset within the buffered stream and
    // skip just the headers so the payload can go directly into a Java array.
    env.call_method(stream, "reset", "()V", &[])?;
    let mut remaining = frame.body_offset as i64;
    while remaining > 0 {
        let skipped = env
            .call_method(stream, "skip", "(J)J", &[JValue::Long(remaining)])?
            .j()?;
        if skipped <= 0 || skipped > remaining {
            return Err(StreamError::Closed);
        }
        remaining -= skipped;
    }
    let length = frame.length as jint;
    let jpeg = env.new_byte_array(length)?;
    let mut offset = 0;
    while offset < length {
        let read = env
            .call_method(
                stream,
                "read",
                "([BII)I",
                &[
                    JValue::Object(jpeg.as_ref()),
                    JValue::Int(offset),
                    JValue::Int(length - offset),
                ],
            )?
            .i()?;
        if read <= 0 || read > length - offset {
            return Err(StreamError::Closed);
        }
        offset += read;
    }
    Ok(jpeg)
}

#[no_mangle]
pub extern "system" fn Java_local_puentehdmi_visor_NativeCore_readFrame<'local>(
    mut env: JNIEnv<'local>,
    _: JClass<'local>,
    stream: JObject<'local>,
    scratch: JByteArray<'local>,
) -> jbyteArray {
    match read_frame(&mut env, &stream, &scratch) {
        Ok(jpeg) => jpeg.into_raw(),
        Err(error) => {
            let message = match error {
                StreamError::Java(JniError::JavaException) => return std::ptr::null_mut(),
                StreamError::Java(_) => "No se pudo leer el video.",
                StreamError::Invalid(FrameError::Boundary) => {
                    "El puente devolvió un formato de video desconocido."
                }
                StreamError::Invalid(FrameError::Headers) => "Cabeceras de video inválidas.",
                StreamError::Invalid(FrameError::Length) => "Tamaño de imagen inválido.",
                StreamError::Closed => "La transmisión terminó.",
            };
            let _ = env.throw_new("java/io/IOException", message);
            std::ptr::null_mut()
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_local_puentehdmi_visor_NativeCore_isPrivateIpv4(
    mut env: JNIEnv,
    _: JClass,
    value: JString,
) -> jboolean {
    if value.is_null() {
        return JNI_FALSE;
    }
    match env.get_string(&value) {
        Ok(value) if protocol::private_ipv4(&value.to_string_lossy()) => JNI_TRUE,
        _ => JNI_FALSE,
    }
}

#[no_mangle]
pub extern "system" fn Java_local_puentehdmi_visor_NativeCore_isDiscoveryReply(
    mut env: JNIEnv,
    _: JClass,
    value: JString,
    nonce: JString,
    port: jint,
) -> jboolean {
    let Ok(port) = u16::try_from(port) else {
        return JNI_FALSE;
    };
    if value.is_null() || nonce.is_null() {
        return JNI_FALSE;
    }
    let Ok(value) = env.get_string(&value) else {
        return JNI_FALSE;
    };
    let Ok(nonce) = env.get_string(&nonce) else {
        return JNI_FALSE;
    };
    if protocol::discovery_reply(&value.to_string_lossy(), &nonce.to_string_lossy(), port) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_local_puentehdmi_visor_NativeCore_selectTask(
    env: JNIEnv,
    _: JClass,
    tasks: JIntArray,
) -> jint {
    let Ok(count) = env.get_array_length(&tasks) else {
        return 0;
    };
    let mut entries = vec![0; count as usize];
    if env.get_int_array_region(&tasks, 0, &mut entries).is_err() {
        return 0;
    }
    taskbar::select_task(&entries)
}
