// SPDX-License-Identifier: GPL-3.0-only
#include "SpoutDX.h"
#include <memory>
#include <stdexcept>
#include <string>

namespace {
thread_local std::string last_error;
// Match spoutDX::SendImage's locking and frame notification, but leave the
// transparent top and bottom of a persistent texture alone. No SDK changes.
class IslandSender final : public spoutDX {
    unsigned int previousPadding = 0;
public:
    int sendBand(const unsigned char* pixels, unsigned int width, unsigned int height, unsigned int padding) {
        if (!m_bSpoutInitialized || m_Width != width || m_Height != height) previousPadding = 0;
        if (!CheckSender(width, height, m_dwFormat)) return 0;
        // If the receiver is busy, keep the extent of the last successful upload.
        if (!frame.CheckTextureAccess(m_pSharedTexture)) return 2;
        const unsigned int top = padding < previousPadding ? padding : previousPadding;
        const unsigned int pitch = width * 4;
        const D3D11_BOX box = {0, top, 0, width, height - top, 1};
        m_pImmediateContext->UpdateSubresource(m_pSharedTexture, 0, top ? &box : nullptr,
                                               pixels + top * pitch, pitch, 0);
        m_pImmediateContext->Flush();
        frame.SetNewFrame();
        frame.AllowTextureAccess(m_pSharedTexture);
        previousPadding = padding;
        return 1;
    }
};

struct Sender {
    IslandSender dx;
    ~Sender() { dx.ReleaseSender(); dx.CloseDirectX11(); }
};
void failure(const char* message) { last_error = message; }
}
#define API extern "C" __declspec(dllexport)

// All calls for a handle must come from its owner thread. BGRA8 premultiplied, top-down.
API void* spw_spout_create(const char* name, int adapter) noexcept {
    try {
        last_error.clear();
        auto sender = std::make_unique<Sender>();
        if (adapter >= 0 && !sender->dx.SetAdapter(adapter)) throw std::runtime_error("Invalid DXGI adapter");
        if (!sender->dx.OpenDirectX11()) throw std::runtime_error("D3D11 device initialization failed");
        if (!sender->dx.SetSenderName(name)) throw std::runtime_error("Sender name registration failed");
        sender->dx.SetSenderFormat(DXGI_FORMAT_B8G8R8A8_UNORM);
        return sender.release();
    } catch (const std::exception& error) { failure(error.what()); }
      catch (...) { failure("Unknown native initialization error"); }
    return nullptr;
}

// padding is the number of known transparent rows at EACH edge in this frame.
API int spw_spout_send_band(void* handle, const unsigned char* pixels, int width, int height, int padding) noexcept {
    try {
        if (!handle || !pixels || width < 1 || width > 3840 || height < 1 || height > 2160 ||
            padding < 0 || padding > (height - 1) / 2)
            throw std::runtime_error("Invalid frame dimensions or pointer");
        auto& sender = *static_cast<Sender*>(handle);
        if (FAILED(sender.dx.GetDX11Device()->GetDeviceRemovedReason()))
            throw std::runtime_error("D3D11 device lost");
        const int result = sender.dx.sendBand(pixels, width, height, padding);
        if (!result) throw std::runtime_error("Shared texture upload failed");
        return result;
    } catch (const std::exception& error) { failure(error.what()); }
      catch (...) { failure("Unknown native send error"); }
    return 0;
}
API int spw_spout_send(void* handle, const unsigned char* pixels, int width, int height) noexcept {
    // Preserve the original full-frame ABI, including its non-fatal busy case.
    return spw_spout_send_band(handle, pixels, width, height, 0) != 0;
}
API void spw_spout_destroy(void* handle) noexcept { delete static_cast<Sender*>(handle); }
API const char* spw_spout_error() noexcept { return last_error.c_str(); }
API const char* spw_spout_name(void* handle) noexcept {
    return handle ? static_cast<Sender*>(handle)->dx.GetName() : "";
}
