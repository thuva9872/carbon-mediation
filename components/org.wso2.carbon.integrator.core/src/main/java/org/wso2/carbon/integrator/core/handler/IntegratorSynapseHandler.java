/*
 * Copyright (c) 2017, WSO2 Inc. (http://www.wso2.org) All Rights Reserved.
 *
 * WSO2 Inc. licenses this file to you under the Apache License,
 * Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

package org.wso2.carbon.integrator.core.handler;

import org.apache.axis2.Constants;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.synapse.AbstractSynapseHandler;
import org.apache.synapse.MessageContext;
import org.apache.synapse.SynapseException;
import org.apache.synapse.core.axis2.Axis2MessageContext;
import org.apache.synapse.transport.passthru.PassThroughConstants;
import org.apache.synapse.transport.passthru.util.RelayUtils;
import org.wso2.carbon.dataservices.core.odata.ODataServiceHandler;
import org.wso2.carbon.dataservices.core.odata.ODataServiceRegistry;
import org.wso2.carbon.integrator.core.Utils;
import org.wso2.carbon.utils.multitenancy.MultitenantConstants;

import java.io.IOException;
import javax.xml.stream.XMLStreamException;

/**
 * This handler is written to process incoming messages to the passthrough endpoint.
 */
public class IntegratorSynapseHandler extends AbstractSynapseHandler {

    private static final Log log = LogFactory.getLog(IntegratorSynapseHandler.class);
    private static final String IS_ODATA_SERVICE = "IsODataService";
    private static final String TRANSPORT_IN_URL = "TransportInURL";
    private static final String ODATA_SERVICE = "/odata/";

    @Override
    public boolean handleRequestInFlow(MessageContext messageContext) {
        try {
            org.apache.axis2.context.MessageContext axis2MessageContext =
                    ((Axis2MessageContext) messageContext).getAxis2MessageContext();
            Object isODataService = axis2MessageContext.getProperty(IS_ODATA_SERVICE);
            // In this if block we are skipping proxy services, inbound related message contexts & api.
            if (axis2MessageContext.getProperty(TRANSPORT_IN_URL) != null && isODataService != null) {
                RelayUtils.buildMessage(axis2MessageContext);
                ODataServletRequest request = new ODataServletRequest(axis2MessageContext);
                ODataServletResponse response = new ODataServletResponse(axis2MessageContext);
                processServletRequest(request, response);
                streamResponseBack(response, messageContext, axis2MessageContext);
            }
        } catch (IOException | XMLStreamException e) {
            this.handleException("Error occurred in integrator handler.", e, messageContext);
        }
        return true;
    }

    /**
     * This method initiates processing the servlet request.
     *
     * @param request  OData Servlet request.
     * @param response OData Servlet response.
     */
    private void processServletRequest(ODataServletRequest request, ODataServletResponse response) {
        String[] serviceParams = request.getRequestURI().split(ODATA_SERVICE)[1].split("/");
        try {
            String domain = "";
            String serviceRootPath = "";
            String serviceKey = "";
            if (serviceParams[0].equals("t")) {
                domain = serviceParams[1];
                serviceRootPath = "/" + serviceParams[2] + "/" + serviceParams[3];
                serviceKey = serviceParams[2] + serviceParams[3];
            } else {
                domain = MultitenantConstants.SUPER_TENANT_DOMAIN_NAME;
                serviceRootPath = "/" + serviceParams[0] + "/" + serviceParams[1];
                serviceKey = serviceParams[0] + serviceParams[1];
            }
            ODataServiceRegistry registry = ODataServiceRegistry.getInstance();
            ODataServiceHandler oDataServiceHandler = registry.getServiceHandler(serviceKey, domain);
            process(request, response, serviceRootPath, oDataServiceHandler);
        } catch (ArrayIndexOutOfBoundsException e) {
            if (log.isDebugEnabled()) {
                log.debug("ArrayIndexOutOfBoundsException exception occurred, when accessing the service parameters "
                                  + "from the request. " + e);
            }
            response.setStatus(org.wso2.carbon.integrator.core.Constants.BAD_REQUEST);
        }
    }

    /**
     * This method will process the servlet request and builds the response.
     *
     * @param request             OData Servlet request.
     * @param response            OData Servlet response.
     * @param serviceRootPath     Path of the request URL.
     * @param oDataServiceHandler Service handler to process the Servlet request and the response.
     */
    private void process(ODataServletRequest request, ODataServletResponse response, String serviceRootPath,
                         ODataServiceHandler oDataServiceHandler) {
        if (oDataServiceHandler != null) {
            Thread streamThread = new Thread(() -> {
                try {
                    oDataServiceHandler.process(request, response, serviceRootPath);
                } catch (Exception e) {
                    if (log.isDebugEnabled()) {
                        log.debug("Failed to process the servlet request. " + e);
                    }
                    throw new SynapseException("Error occurred while processing the request.", e);
                } finally {
                    response.flushOutputStream();
                }
            });
            streamThread.start();
        } else {
            if (log.isDebugEnabled()) {
                log.debug("Couldn't find the ODataService Handler for " + serviceRootPath + " Service.");
            }
            response.setStatus(org.wso2.carbon.integrator.core.Constants.NOT_IMPLEMENTED);
        }
    }

    /**
     * This method starts streaming the response from the server to the client.
     *
     * @param response       OData Servlet response.
     * @param messageContext Message context.
     * @throws XMLStreamException if unexpected processing errors occurred while building the message.
     * @throws IOException        if any interrupted I/O operations occurred while building the message.
     */
    private void streamResponseBack(ODataServletResponse response, MessageContext messageContext,
                                    org.apache.axis2.context.MessageContext axis2MessageContext)
            throws XMLStreamException, IOException {
        axis2MessageContext.setProperty(Constants.Configuration.MESSAGE_TYPE,
                                        org.wso2.carbon.integrator.core.Constants.TEXT_CONTENT_TYPE);
        axis2MessageContext.removeProperty(PassThroughConstants.NO_ENTITY_BODY);
        messageContext.setTo(null);
        messageContext.setResponse(true);
        ODataAxisEngine oDataAxisEngine = new ODataAxisEngine();
        oDataAxisEngine.stream(axis2MessageContext, response);
    }

    @Override
    public boolean handleRequestOutFlow(MessageContext messageContext) {
        return true;
    }

    @Override
    public boolean handleResponseInFlow(MessageContext messageContext) {
        return true;
    }

    @Override
    public boolean handleResponseOutFlow(MessageContext messageContext) {
        return true;
    }

    private void handleException(String msg, Exception e, MessageContext msgContext) {
        log.error(msg, e);
        if (msgContext.getServiceLog() != null) {
            msgContext.getServiceLog().error(msg, e);
        }
        throw new SynapseException(msg, e);
    }
}
