package com.nemaz.school.realtime.infrastructure;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.support.AbstractSubscribableChannel;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.DelegatingWebSocketMessageBrokerConfiguration;
import org.springframework.web.socket.messaging.SubProtocolWebSocketHandler;

/**
 * What {@code @EnableWebSocketMessageBroker} imports, with one change: sessions are {@link ErrorFrameFirstSession}.
 * {@link RealtimeConfig} still configures the broker.
 */
@Configuration(proxyBeanMethods = false)
class RealtimeBrokerConfig extends DelegatingWebSocketMessageBrokerConfiguration {

	@Bean
	@Override
	public WebSocketHandler subProtocolWebSocketHandler(AbstractSubscribableChannel clientInboundChannel,
			AbstractSubscribableChannel clientOutboundChannel) {
		SubProtocolWebSocketHandler handler = new SubProtocolWebSocketHandler(clientInboundChannel, clientOutboundChannel) {
			@Override
			protected WebSocketSession decorateSession(WebSocketSession session) {
				return new ErrorFrameFirstSession(session, getSendTimeLimit(), getSendBufferSizeLimit());
			}
		};
		handler.setPhase(getPhase());
		return handler;
	}

}
