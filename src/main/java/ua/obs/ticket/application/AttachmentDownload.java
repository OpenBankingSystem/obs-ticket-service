package ua.obs.ticket.application;

public record AttachmentDownload(String fileName, String contentType, byte[] content) { }
