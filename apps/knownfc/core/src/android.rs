//! JNI entry points for `cc.iwakura.knownfc.Core`.

use crate::present;
use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use std::path::Path;

fn answer(env: &mut JNIEnv, text: String) -> jstring {
    env.new_string(text).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

/// `external fun describeBackup(path: String): String`
#[no_mangle]
pub extern "system" fn Java_cc_iwakura_knownfc_Core_describeBackup<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
) -> jstring {
    let path: String = match env.get_string(&path) {
        Ok(path) => path.into(),
        Err(_) => return answer(&mut env, present::error_json("Ruta de respaldo inválida")),
    };
    let json = std::panic::catch_unwind(|| present::backup_json(Path::new(&path)))
        .unwrap_or_else(|_| present::error_json("El respaldo no se pudo interpretar"));
    answer(&mut env, json)
}
