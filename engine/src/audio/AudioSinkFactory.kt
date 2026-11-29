package org.meshtastic.aether.audio

/**
 * The platform's speaker output; each target supplies its own on platform APIs. It plays [requested] when the output
 * device takes that many channels and falls back to stereo otherwise; [AudioSink.layout] says which it got.
 */
expect fun createAudioSink(requested: ChannelLayout = ChannelLayout.Stereo): AudioSink
