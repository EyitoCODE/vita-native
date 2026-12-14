#pragma once
#include "android_vk_session.hpp"
#include "ahb_image_bridge.hpp"
#include <zerofg/zerofg.h>
#include <array>
#include <utility>
#include <vector>

namespace lsfg_android {
// The shared capture and presentation code releases each AHB in GENERAL to
// EXTERNAL. Take ownership only for the duration of the interpolation pass.
struct ZeroBridge {
    std::unique_ptr<zerofg::Interpolator> engine;
    // Two real images followed by up to three independent intermediate images.
    std::array<zerofg::Image, 5> images{};
    uint32_t imageCount = 0;

    bool start(VulkanSession& vk, const AhbImage& first, const AhbImage& second,
               const std::vector<AhbImage>& outputs, bool quality) {
        if (outputs.empty() || outputs.size() > 3) return false;
        imageCount = 2 + static_cast<uint32_t>(outputs.size());
        const auto& output = outputs.front();
        zerofg::CreateInfo info{};
        info.vulkan.instance = vk.instance;
        info.vulkan.device = vk.device;
        info.vulkan.physical_device = vk.physicalDevice;
        info.vulkan.get_instance_proc_addr = vkGetInstanceProcAddr;
        info.capabilities.effective_api_version = VK_API_VERSION_1_3;
        info.capabilities.synchronization2_enabled = true;
        info.capabilities.shader_storage_image_extended_formats_enabled = true;
        info.mode = quality ? zerofg::Mode::kZero : zerofg::Mode::kReallyZero;
        info.backend = zerofg::Backend::kCompat;
        // Repeated phases of one pair require distinct contexts. A single
        // midpoint can reuse one context after its submission fence signals.
        info.frame_context_count = outputs.size() == 1 ? 1 : imageCount;
        engine = zerofg::Interpolator::Create(info);
        if (!engine || engine->Resize(first.extent.width, first.extent.height,
                                      first.format, output.format) != zerofg::Status::kSuccess) return false;
        for (unsigned i = 0; i < imageCount; ++i) {
            const auto& src = i == 0 ? first : i == 1 ? second : outputs[i - 2];
            if (src.extent.width != first.extent.width || src.extent.height != first.extent.height ||
                src.format != (i < 2 ? first.format : output.format)) return false;
            auto& image = images[i];
            image.image = src.image;
            image.layout = VK_IMAGE_LAYOUT_GENERAL;
            image.format = src.format;
            image.width = src.extent.width;
            image.height = src.extent.height;
            image.usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_STORAGE_BIT |
                          VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
            image.creation_facts_known = true;
            image.active_rect = {0, 0, image.width, image.height};
            VkImageViewCreateInfo view{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
            view.image = image.image;
            view.viewType = VK_IMAGE_VIEW_TYPE_2D;
            view.format = image.format;
            view.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
            if (vk.fn.vkCreateImageView(vk.device, &view, nullptr, &image.view) != VK_SUCCESS) return false;
        }
        return true;
    }

    bool generate(VulkanSession& vk, int prev, int current, uint64_t sequence, uint32_t multiplier) {
        if (multiplier < 2 || multiplier >= imageCount) return false;
        VkCommandBuffer cmd{};
        VkFence fence{};
        if (!engine || !acquireCommandRing(vk, cmd, fence)) return false;
        VkCommandBufferBeginInfo begin{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
        begin.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
        if (vk.fn.vkBeginCommandBuffer(cmd, &begin) != VK_SUCCESS) return false;
        VkImageMemoryBarrier barriers[5]{};
        const uint32_t activeImages = multiplier + 1;
        for (unsigned i = 0; i < activeImages; ++i) {
            auto& b = barriers[i];
            b.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
            b.dstAccessMask = i >= 2 ? (VK_ACCESS_SHADER_WRITE_BIT | VK_ACCESS_TRANSFER_WRITE_BIT)
                                     : VK_ACCESS_SHADER_READ_BIT;
            b.oldLayout = b.newLayout = VK_IMAGE_LAYOUT_GENERAL;
            b.srcQueueFamilyIndex = VK_QUEUE_FAMILY_EXTERNAL;
            b.dstQueueFamilyIndex = vk.computeFamilyIdx;
            b.image = images[i].image;
            b.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        }
        constexpr auto stages = VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_TRANSFER_BIT;
        vk.fn.vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, stages, 0,
                                   0, nullptr, 0, nullptr, activeImages, barriers);
        images[prev].sequence = sequence - 1;
        images[current].sequence = sequence;
        for (uint32_t phase = 1; phase < multiplier; ++phase) {
            if (engine->Interpolate(cmd, phase - 1, images[prev], images[current],
                    static_cast<float>(phase) / multiplier, images[phase + 1]) != zerofg::Status::kSuccess) {
                vk.fn.vkResetCommandBuffer(cmd, 0);
                return false;
            }
        }
        for (uint32_t i = 0; i < activeImages; ++i) {
            auto& b = barriers[i];
            std::swap(b.srcAccessMask, b.dstAccessMask);
            std::swap(b.srcQueueFamilyIndex, b.dstQueueFamilyIndex);
        }
        vk.fn.vkCmdPipelineBarrier(cmd, stages, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, 0,
                                   0, nullptr, 0, nullptr, activeImages, barriers);
        // Keep both inputs alive until all phases of the pair finish.
        if (vk.fn.vkEndCommandBuffer(cmd) != VK_SUCCESS || !submitCommandRing(vk, cmd, fence)) return false;
        return waitCommandRing(vk, fence) || vk.fn.vkQueueWaitIdle(vk.computeQueue) == VK_SUCCESS;
    }

    void stop(VulkanSession& vk) {
        if (vk.device && engine) vk.fn.vkDeviceWaitIdle(vk.device);
        engine.reset();
        imageCount = 0;
        for (auto& image : images) {
            if (image.view) vk.fn.vkDestroyImageView(vk.device, image.view, nullptr);
            image = {};
        }
    }
};
} // namespace lsfg_android
