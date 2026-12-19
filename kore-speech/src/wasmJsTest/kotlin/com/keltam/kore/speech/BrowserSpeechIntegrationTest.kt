@file:OptIn(ExperimentalWasmJsInterop::class)

package com.keltam.kore.speech

import kotlin.test.Test

class BrowserSpeechIntegrationTest {
    @Test
    fun givenElReconocedorDelNavegador_whenSeEscuchaLuegoSeCancela_thenUsaLaApiYLimpiaLosListeners() =
        testBrowserRecognition(install = ::fixture)

    @Test
    fun givenDistintosPermisosYDispositivos_whenConsultaDisponibilidad_thenSoloBloqueaSinMicrofonoConfirmado() =
        testBrowserMicrophone(install = ::fixture)
}

private fun fixture(): BrowserSpeechFixture {
    val handle = install()
    return BrowserSpeechFixture(
        configure = handle::configure,
        result = handle::result,
        error = handle::error,
        configuration = handle::configuration,
        starts = handle::starts,
        stops = handle::stops,
        aborts = handle::aborts,
        hasHandlers = handle::hasHandlers,
        deviceListeners = handle::deviceListeners,
        restore = handle::restore,
    )
}

private external interface BrowserFixtureHandle : JsAny {
    fun configure(
        kind: String,
        label: String,
        permission: String,
    )

    fun result(
        text: String,
        isFinal: Boolean,
    )

    fun error(code: String)

    fun configuration(): String

    fun starts(): Int

    fun stops(): Int

    fun aborts(): Int

    fun hasHandlers(): Boolean

    fun deviceListeners(): Int

    fun restore()
}

@JsFun(
    code = """() => {
    var navigator = globalThis.navigator;
    var recognitionDescriptor = Object.getOwnPropertyDescriptor(globalThis, 'SpeechRecognition');
    var devicesDescriptor = Object.getOwnPropertyDescriptor(navigator, 'mediaDevices');
    var permissionsDescriptor = Object.getOwnPropertyDescriptor(navigator, 'permissions');
    var devices = [];
    var permission = 'prompt';
    var current;
    var starts = 0;
    var stops = 0;
    var aborts = 0;
    var deviceListeners = new Set();
    var handlers = ['onstart', 'onaudiostart', 'onspeechend', 'onresult', 'onerror', 'onend'];

    function replace(target, name, value) {
        Object.defineProperty(target, name, { configurable: true, value: value });
    }
    function restore(target, name, descriptor) {
        if (descriptor) Object.defineProperty(target, name, descriptor);
        else delete target[name];
    }
    function Recognition() { current = this; }
    Recognition.prototype.start = function () {
        starts++;
        this.onstart();
        this.onaudiostart();
    };
    Recognition.prototype.stop = function () { stops++; };
    Recognition.prototype.abort = function () { aborts++; };

    replace(globalThis, 'SpeechRecognition', Recognition);
    replace(navigator, 'mediaDevices', {
        enumerateDevices: function () { return Promise.resolve(devices); },
        addEventListener: function (name, listener) {
            if (name === 'devicechange') deviceListeners.add(listener);
        },
        removeEventListener: function (name, listener) {
            if (name === 'devicechange') deviceListeners.delete(listener);
        }
    });
    replace(navigator, 'permissions', {
        query: function (descriptor) {
            if (descriptor.name !== 'microphone' || permission === 'unsupported') return Promise.reject();
            return Promise.resolve({ state: permission });
        }
    });
    return {
        configure: function (kind, label, state) {
            devices = kind ? [{ kind: kind, label: label }] : [];
            permission = state;
        },
        result: function (text, isFinal) {
            var part = [{ transcript: text }];
            part.isFinal = isFinal;
            current.onresult({ results: [part] });
        },
        error: function (code) { current.onerror({ error: code }); },
        configuration: function () {
            return [current.lang, current.interimResults, current.continuous, current.maxAlternatives].join(',');
        },
        starts: function () { return starts; },
        stops: function () { return stops; },
        aborts: function () { return aborts; },
        hasHandlers: function () { return handlers.some(function (name) { return current[name] != null; }); },
        deviceListeners: function () { return deviceListeners.size; },
        restore: function () {
            restore(globalThis, 'SpeechRecognition', recognitionDescriptor);
            restore(navigator, 'mediaDevices', devicesDescriptor);
            restore(navigator, 'permissions', permissionsDescriptor);
        }
    };
}""",
)
private external fun install(): BrowserFixtureHandle
