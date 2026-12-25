use std::fs::File;
use std::io::{Read, Seek, SeekFrom};
use std::marker::PhantomData;
use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use rodio::source::{SeekError, Source};
use rodio::{ChannelCount, DeviceSinkBuilder, MixerDeviceSink, Player, SampleRate};
use serde_json::{Value, json};
use stream_download::http::HttpStream;
use stream_download::http::reqwest::{Client, Url};
use stream_download::source::DecodeError;
use stream_download::storage::temp::TempStorageProvider;
use stream_download::{Settings, StreamDownload};
use symphonia::core::audio::{AudioBufferRef, SampleBuffer, SignalSpec};
use symphonia::core::codecs::{
    CODEC_TYPE_NULL, CodecRegistry, Decoder as SymphoniaDecoder, DecoderOptions,
};
use symphonia::core::errors::Error as SymphoniaError;
use symphonia::core::formats::{FormatOptions, FormatReader, SeekMode, SeekTo};
use symphonia::core::io::{MediaSource, MediaSourceStream, MediaSourceStreamOptions};
use symphonia::core::meta::MetadataOptions;
use symphonia::core::probe::Hint;
use symphonia::core::units;
use symphonia_adapter_libopus::OpusDecoder;
use tauri::{AppHandle, Manager};

const FAKE_SRC_PREFIX: &str = "app://resolve/";
// Same user agent used to download audio in src/utils.ts.
const USER_AGENT: &str = "Mozilla/5.0 (X11; Linux x86_64; rv:153.0) Gecko/20100101 Firefox/153.0";

struct PlayItem {
    id: String,
    src: String,
}

#[derive(Default)]
struct Inner {
    sink: Option<MixerDeviceSink>,
    player: Option<Arc<Player>>,
}

pub struct DesktopPlayer {
    inner: Mutex<Inner>,
    // Serializes `play` calls so concurrent calls cannot interleave
    // downloads/appends into each other's players.
    play_lock: tauri::async_runtime::Mutex<()>,
}

impl DesktopPlayer {
    pub fn new() -> Self {
        Self::default()
    }

    /// Stops the previous player (if any) and installs a new one on the
    /// shared output sink, opening the sink on first use.
    fn replace_player(&self) -> Result<Arc<Player>, String> {
        let mut inner = self.inner.lock().unwrap_or_else(|e| e.into_inner());

        if inner.sink.is_none() {
            let mut sink = DeviceSinkBuilder::open_default_sink()
                .map_err(|e| format!("could not open audio device: {e}"))?;
            sink.log_on_drop(false);
            inner.sink = Some(sink);
        }

        if let Some(previous) = &inner.player {
            previous.stop();
        }

        let player = Arc::new(Player::connect_new(
            inner.sink.as_ref().expect("sink just opened").mixer(),
        ));
        inner.player = Some(Arc::clone(&player));
        Ok(player)
    }
}

impl Default for DesktopPlayer {
    fn default() -> Self {
        Self {
            inner: Mutex::new(Inner::default()),
            play_lock: tauri::async_runtime::Mutex::new(()),
        }
    }
}

/// Adapts any `Read + Seek` reader to symphonia's `MediaSource`.
struct MediaReader<R> {
    inner: R,
    byte_len: Option<u64>,
}

impl<R: Read> Read for MediaReader<R> {
    fn read(&mut self, buf: &mut [u8]) -> std::io::Result<usize> {
        self.inner.read(buf)
    }
}

impl<R: Seek> Seek for MediaReader<R> {
    fn seek(&mut self, pos: SeekFrom) -> std::io::Result<u64> {
        self.inner.seek(pos)
    }
}

impl<R: Read + Seek + Send + Sync + 'static> MediaSource for MediaReader<R> {
    fn is_seekable(&self) -> bool {
        true
    }

    fn byte_len(&self) -> Option<u64> {
        self.byte_len
    }
}

/// `rodio::Source` backed by symphonia demuxing/decoding with a custom
/// codec registry that adds Opus (via libopus) to the default codecs.
/// `rodio::Decoder` cannot be used for this because it hardcodes
/// `symphonia::default::get_codecs()`.
struct SymphoniaSource<R> {
    format: Box<dyn FormatReader>,
    decoder: Box<dyn SymphoniaDecoder>,
    track_id: u32,
    spec: SignalSpec,
    buffer: SampleBuffer<f32>,
    offset: usize,
    total_duration: Option<Duration>,
    _phantom: PhantomData<R>,
}

impl<R: Read + Seek + Send + Sync + 'static> SymphoniaSource<R> {
    fn new(reader: R, byte_len: Option<u64>) -> Result<Self, String> {
        let mss = MediaSourceStream::new(
            Box::new(MediaReader {
                inner: reader,
                byte_len,
            }),
            MediaSourceStreamOptions::default(),
        );
        let format_options = FormatOptions {
            enable_gapless: true,
            ..Default::default()
        };
        let mut probed = symphonia::default::get_probe()
            .format(
                &Hint::new(),
                mss,
                &format_options,
                &MetadataOptions::default(),
            )
            .map_err(|e| e.to_string())?;

        let mut registry = CodecRegistry::new();
        symphonia::default::register_enabled_codecs(&mut registry);
        registry.register_all::<OpusDecoder>();

        let track = probed
            .format
            .tracks()
            .iter()
            .find(|track| {
                track.codec_params.codec != CODEC_TYPE_NULL
                    && registry.get_codec(track.codec_params.codec).is_some()
            })
            .or_else(|| probed.format.tracks().first())
            .ok_or("no track found in stream")?;

        let track_id = track.id;
        let codec_params = track.codec_params.clone();
        let total_duration = codec_params
            .time_base
            .zip(codec_params.n_frames)
            .map(|(base, frames)| Duration::from(base.calc_time(frames)))
            .filter(|duration| !duration.is_zero());

        let mut decoder = registry
            .make(&codec_params, &DecoderOptions::default())
            .map_err(|e| e.to_string())?;

        let decoded = loop {
            let packet = match probed.format.next_packet() {
                Ok(packet) => packet,
                // Immediate EOF: fall through with an empty buffer so the
                // spec fallback below decides whether this is playable.
                Err(SymphoniaError::IoError(_)) => break decoder.last_decoded(),
                Err(e) => return Err(e.to_string()),
            };
            if packet.track_id() != track_id {
                continue;
            }
            match decoder.decode(&packet) {
                Ok(decoded) if decoded.frames() > 0 => break decoded,
                Ok(_) => continue,
                Err(SymphoniaError::DecodeError(_)) => continue,
                Err(e) => return Err(e.to_string()),
            }
        };

        let mut spec = decoded.spec().to_owned();
        if spec.rate == 0 || spec.channels.count() == 0 {
            // No packet decoded yet; fall back to the track parameters.
            match (codec_params.sample_rate, codec_params.channels) {
                (Some(rate), Some(channels)) if rate > 0 && channels.count() > 0 => {
                    spec = SignalSpec::new(rate, channels);
                }
                _ => return Err("no audio frames could be decoded".to_string()),
            }
        }

        let buffer = Self::make_buffer(decoded, &spec);
        if buffer.is_empty() {
            return Err("no audio frames could be decoded".to_string());
        }

        Ok(Self {
            format: probed.format,
            decoder,
            track_id,
            spec,
            buffer,
            offset: 0,
            total_duration,
            _phantom: PhantomData,
        })
    }

    fn make_buffer(decoded: AudioBufferRef, spec: &SignalSpec) -> SampleBuffer<f32> {
        let duration = units::Duration::from(decoded.capacity() as u64);
        let mut buffer = SampleBuffer::<f32>::new(duration, *spec);
        buffer.copy_interleaved_ref(decoded);
        buffer
    }

    fn refill(&mut self) -> bool {
        loop {
            let packet = match self.format.next_packet() {
                Ok(packet) => packet,
                Err(_) => return false,
            };
            if packet.track_id() != self.track_id {
                continue;
            }
            match self.decoder.decode(&packet) {
                Ok(decoded) if decoded.frames() > 0 => {
                    self.spec = decoded.spec().to_owned();
                    self.buffer = Self::make_buffer(decoded, &self.spec);
                    self.offset = 0;
                    return true;
                }
                Ok(_) => continue,
                Err(SymphoniaError::DecodeError(_)) => continue,
                Err(_) => return false,
            }
        }
    }
}

impl<R: Read + Seek + Send + Sync + 'static> Iterator for SymphoniaSource<R> {
    type Item = f32;

    fn next(&mut self) -> Option<f32> {
        if self.offset >= self.buffer.len() && !self.refill() {
            return None;
        }
        let sample = *self.buffer.samples().get(self.offset)?;
        self.offset += 1;
        Some(sample)
    }
}

impl<R: Read + Seek + Send + Sync + 'static> Source for SymphoniaSource<R> {
    fn current_span_len(&self) -> Option<usize> {
        Some(self.buffer.len())
    }

    fn channels(&self) -> ChannelCount {
        ChannelCount::new(self.spec.channels.count() as u16)
            .expect("audio should always have at least one channel")
    }

    fn sample_rate(&self) -> SampleRate {
        SampleRate::new(self.spec.rate).expect("audio should always have a non zero sample rate")
    }

    fn total_duration(&self) -> Option<Duration> {
        self.total_duration
    }

    fn try_seek(&mut self, pos: Duration) -> Result<(), SeekError> {
        let time_base = self
            .decoder
            .codec_params()
            .time_base
            .ok_or(SeekError::NotSupported {
                underlying_source: std::any::type_name::<Self>(),
            })?;

        // Seeking should saturate at the end of the stream.
        let target = match self.total_duration {
            Some(total) if pos > total => total,
            _ => pos,
        };

        let channels = self.spec.channels.count();
        let active_channel = if channels == 0 {
            0
        } else {
            self.offset % channels
        };

        let seeked = self
            .format
            .seek(
                SeekMode::Accurate,
                SeekTo::Time {
                    time: target.into(),
                    track_id: Some(self.track_id),
                },
            )
            .map_err(|e| SeekError::Other(Arc::new(std::io::Error::other(e.to_string()))))?;

        self.decoder.reset();
        // Force the next call to `next` to decode a fresh packet.
        self.offset = usize::MAX;

        // Accurate seeking lands on or before the target; skip the rest.
        let mut samples_to_skip = (Duration::from(
            time_base.calc_time(seeked.required_ts.saturating_sub(seeked.actual_ts)),
        )
        .as_secs_f32()
            * self.spec.rate as f32
            * channels as f32)
            .ceil() as usize;
        if channels > 0 {
            samples_to_skip -= samples_to_skip % channels;
        }
        for _ in 0..samples_to_skip {
            if self.next().is_none() {
                break;
            }
        }

        for _ in 0..active_channel {
            if self.next().is_none() {
                break;
            }
        }

        Ok(())
    }
}

enum DecodedSource {
    File(SymphoniaSource<File>),
    Stream(SymphoniaSource<StreamDownload<TempStorageProvider>>),
}

impl DecodedSource {
    fn append_to(self, player: &Player) {
        match self {
            DecodedSource::File(source) => player.append(source),
            DecodedSource::Stream(source) => player.append(source),
        }
    }
}

pub async fn play(app: AppHandle, payload: Value) -> Result<Value, String> {
    let mut items = parse_items(&payload)?;

    if payload
        .get("shuffle")
        .and_then(Value::as_bool)
        .unwrap_or(false)
    {
        shuffle(&mut items);
    }

    if app.try_state::<DesktopPlayer>().is_none() {
        app.manage(DesktopPlayer::new());
    }

    let state = app.state::<DesktopPlayer>();
    let _play_guard = state.play_lock.lock().await;

    let client = Client::builder()
        .user_agent(USER_AGENT)
        .connect_timeout(Duration::from_secs(30))
        .build()
        .map_err(|e| format!("could not create http client: {e}"))?;

    // Open the first playable item before replacing the current
    // player, so an all-unplayable list leaves playback untouched.
    let mut first: Option<(usize, DecodedSource)> = None;
    let mut last_error = String::new();
    for (index, item) in items.iter().enumerate() {
        match open_source(&app, &client, item).await {
            Ok(decoded) => {
                first = Some((index, decoded));
                break;
            }
            Err(error) => {
                log::warn!("[player] skipping {}: {error}", item.id);
                last_error = error;
            }
        }
    }

    let Some((first_index, first_decoded)) = first else {
        return Err(if last_error.is_empty() {
            "play: no playable items".to_string()
        } else {
            last_error
        });
    };

    let player = state.replace_player()?;
    first_decoded.append_to(&player);

    // The first item is already playing while the rest are queued.
    for item in &items[first_index + 1..] {
        match open_source(&app, &client, item).await {
            Ok(decoded) => decoded.append_to(&player),
            Err(error) => log::warn!("[player] skipping {}: {error}", item.id),
        }
    }

    Ok(Value::Null)
}

fn parse_items(payload: &Value) -> Result<Vec<PlayItem>, String> {
    let raw_items = payload
        .get("items")
        .and_then(Value::as_array)
        .ok_or("play: payload.items must be an array")?;

    let items: Vec<PlayItem> = raw_items
        .iter()
        .map(|value| {
            let field = |key: &str| value[key].as_str().unwrap_or_default().to_string();

            PlayItem {
                id: field("id"),
                src: field("src"),
            }
        })
        .collect();

    if items.is_empty() {
        Err("play: no items with a src".to_string())
    } else {
        Ok(items)
    }
}

/// Resolves an unresolved (`app://resolve/<id>`) item to a playable src by
/// asking the YouTube sidecar for the audio item, mirroring the frontend's
/// `youtube_plugin.get({ id })` call.
async fn resolve_src(app: &AppHandle, id: &str) -> Result<String, String> {
    let audio = crate::desktop::youtube::call(app.clone(), "get", json!({ "id": id }))
        .await
        .map_err(|e| format!("could not resolve audio {id}: {e}"))?;

    audio
        .get("src")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|src| !src.is_empty() && !src.starts_with(FAKE_SRC_PREFIX))
        .map(str::to_string)
        .ok_or_else(|| format!("audio {id} has no resolved src"))
}

async fn open_source(
    app: &AppHandle,
    client: &Client,
    item: &PlayItem,
) -> Result<DecodedSource, String> {
    let resolved_src: String;
    let src: &str = match item.src.trim().strip_prefix(FAKE_SRC_PREFIX) {
        Some(_) => {
            let id = item.id.as_str();
            resolved_src = resolve_src(app, id).await?;
            &resolved_src
        }
        None => item.src.trim(),
    };

    if src.starts_with("https://") {
        let url =
            Url::parse(src).map_err(|e| format!("could not parse {} ({src}): {e}", item.id))?;

        let http_stream = match HttpStream::new(client.clone(), url).await {
            Ok(stream) => stream,
            Err(error) => {
                return Err(format!(
                    "could not download {} ({src}): {}",
                    item.id,
                    error.decode_error().await
                ));
            }
        };

        // The download runs in the background from here on; opening the
        // source below only waits for the container header and the first
        // packet, so playback starts almost immediately. Reads block
        // until the needed bytes arrive, and seeking restarts the
        // download from the requested position when required.
        let reader = match StreamDownload::from_stream(
            http_stream,
            TempStorageProvider::new(),
            // Allow reads as soon as data arrives instead of waiting
            // for the default 256 KiB prefetch.
            Settings::default().prefetch_bytes(0),
        )
        .await
        {
            Ok(reader) => reader,
            Err(error) => {
                return Err(format!(
                    "could not stream {} ({src}): {}",
                    item.id,
                    error.decode_error().await
                ));
            }
        };

        let byte_len = reader.content_length();
        // Probing and decoding the first packet performs blocking reads
        // on the download, so keep it off the async runtime.
        let opened =
            tauri::async_runtime::spawn_blocking(move || SymphoniaSource::new(reader, byte_len))
                .await;
        let source = opened
            .map_err(|e| format!("could not decode {} ({src}): {e}", item.id))?
            .map_err(|e| format!("could not decode {} ({src}): {e}", item.id))?;

        return Ok(DecodedSource::Stream(source));
    }

    let path = src.strip_prefix("file://").unwrap_or(src);
    let file = File::open(path).map_err(|e| format!("could not open {} ({path}): {e}", item.id))?;
    let byte_len = file.metadata().map(|metadata| metadata.len()).ok();

    SymphoniaSource::new(file, byte_len)
        .map(DecodedSource::File)
        .map_err(|e| format!("could not decode {} ({path}): {e}", item.id))
}

fn shuffle(items: &mut [PlayItem]) {
    if items.len() < 2 {
        return;
    }

    // Small xorshift PRNG seeded from the clock; avoids a new dependency
    // just to shuffle the queue.
    let mut seed = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_nanos() as u64)
        .unwrap_or_default()
        .max(1)
        ^ (u64::from(std::process::id()) << 32);

    let mut next = move || {
        seed ^= seed >> 12;
        seed ^= seed << 25;
        seed ^= seed >> 27;
        seed.wrapping_mul(0x2545_F491_4F6C_DD1D)
    };

    for i in (1..items.len()).rev() {
        let j = (next() % (i + 1) as u64) as usize;
        items.swap(i, j);
    }
}
